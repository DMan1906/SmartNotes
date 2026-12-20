package com.smartnotes.tablet.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import com.smartnotes.engine.ai.PinnedAiNoteCard
import com.smartnotes.engine.brush.BrushEngine
import com.smartnotes.engine.brush.BrushPreset
import com.smartnotes.engine.brush.ContinuousArcResampler
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.grid.DynamicGridEngine
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.CanvasLayer
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.LayerKind
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.notebook.NotebookPage
import com.smartnotes.engine.notebook.NotebookPageLayout
import com.smartnotes.engine.smart.LassoDownResult
import com.smartnotes.engine.smart.LassoHandle
import com.smartnotes.engine.smart.LassoSelectionController
import com.smartnotes.engine.smart.LassoState
import com.smartnotes.engine.smart.LassoTransform
import com.smartnotes.engine.smart.ShapeHoldDetector
import com.smartnotes.engine.smart.ShapeSnapClassifier
import com.smartnotes.engine.smart.ShapeSnapRecognizer
import com.smartnotes.engine.smart.ShapeSnapResult
import com.smartnotes.engine.smart.SmartTapeBlock
import com.smartnotes.engine.smart.toShapeType
import com.smartnotes.engine.spatial.CanvasViewportController
import com.smartnotes.engine.spatial.SpatialRTree
import com.smartnotes.engine.spatial.ViewportConstraints
import com.smartnotes.engine.stylus.FilterTouchSample
import com.smartnotes.engine.stylus.FingerInputMode
import com.smartnotes.engine.stylus.FocusPenInputController
import com.smartnotes.engine.stylus.HapticCue
import com.smartnotes.engine.stylus.HoverCursorState
import com.smartnotes.engine.stylus.InputFilterResult
import com.smartnotes.engine.stylus.InputRejectionFilter
import com.smartnotes.engine.stylus.PenAction
import com.smartnotes.engine.stylus.PointerKind
import com.smartnotes.engine.stylus.PointerPhase
import com.smartnotes.engine.tools.CadSnapEngine
import com.smartnotes.engine.tools.PrecisionGuidesState
import com.smartnotes.engine.tools.RulerAndProtractor
import com.smartnotes.engine.tools.RulerState
import com.smartnotes.engine.tools.SymmetryConfig
import com.smartnotes.engine.tools.SymmetryMode
import com.smartnotes.tablet.data.local.CanvasTextLabelEntity
import com.smartnotes.tablet.pdf.AndroidPdfiumRenderer
import com.smartnotes.tablet.ui.CanvasCacheMutation
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class CanvasPerfMetrics(
    val fps: Int = 120,
    val frameMs: Float = 2.0f,
    val drawCalls: Int = 1,
)

enum class CursorSource {
    NONE,
    HOVER,
    TOUCH_ACTIVE,
}

/**
 * Single unified cursor state preventing duplicate hover + active-touch eraser rings.
 * While `TOUCH_ACTIVE`, hover cursor updates are strictly ignored; on UP / CANCEL / HOVER_EXIT,
 * `visible` resets to `false` so zero ghost rings remain on screen.
 */
data class ActiveCursorState(
    val screenX: Float = 0f,
    val screenY: Float = 0f,
    val radiusPx: Float = 12f,
    val visible: Boolean = false,
    val isEraser: Boolean = false,
    val orientationRadians: Float = 0f,
    val source: CursorSource = CursorSource.NONE,
)

/**
 * Industry-Standard 120Hz Hardware-Accelerated Canvas Surface for Xiaomi Pad 8 Pro + Focus Pen Pro.
 *
 * Architecture:
 * 1. Precision / Partial Eraser (live geometric splitting + DRAWING raster DstOut + atomic Undo + adaptive ring cursor)
 * 2. 4-Layer Input Rejection Filter (strict TOOL_TYPE & FLAG_CANCELED, 500ms stylus proximity lockout,
 *    3dp/45ms speculative anti-dot buffer, <12ms & <=0.005f micro-tap noise rejection)
 * 3. Convex Capsules / Chisel Convex Hulls + per-stroke saveLayerAlpha isolation (zero holes / bowties)
 * 4. ContinuousArcResampler (persistent residualDistance) + 512x512 TiledCanvasCache (O(1) dry ink + wet ink split)
 * 5. Full LassoSelectionController (polygon >40% selection, 8 resize handles + rotate + drag move + 120Hz Matrix preview)
 */
@SuppressLint("ViewConstructor")
class JetpackInkCanvasView(
    context: Context,
    private val controller: FocusPenInputController,
    private val onStrokeCommitted: (VectorStroke) -> Unit,
    private val onViewportChanged: (CameraViewport) -> Unit,
    private val onPenActions: (List<PenAction>) -> Unit,
    private val onEyedropperSampled: (String) -> Unit = {},
    private val onLassoSelectionChanged: (Set<String>, Set<String>, Set<String>) -> Unit = { _, _, _ -> },
    private val onLassoTransformCommitted: (Set<String>, Set<String>, Set<String>, LassoTransform) -> Unit = { _, _, _, _ -> },
    private val strokeLookup: (String) -> VectorStroke? = { null },
    private val attachedMasksLookup: (Set<String>) -> List<VectorStroke> = { emptyList() },
    private val onEraseSessionStarted: () -> Unit = {},
    private val onEraseStep: (Float, Float, Float, BrushTool) -> BoundingBox? = { _, _, _, _ -> null },
    private val onErasePathCommitted: (List<StrokePoint>, Float, BrushTool) -> Unit = { _, _, _ -> },
    private val onEraseSessionCommitted: () -> Unit = {},
    private val onEraseSessionCanceled: () -> Unit = {},
    private val onSmartTapeCreated: (BoundingBox) -> Unit = {},
    private val onSmartTapeTapped: (SmartTapeBlock) -> Unit = {},
    private val onSmartTapeLongPressed: (SmartTapeBlock, Float, Float) -> Unit = { _, _, _ -> },
    private val onSmartTapeDeletedByEraser: (String) -> Unit = {},
    private val onMathLabelSelected: (String?) -> Unit = {},
    private val onMathLabelTransformed: (CanvasTextLabelEntity) -> Unit = {},
    private val onMathLabelTransformFinished: (CanvasTextLabelEntity, CanvasTextLabelEntity) -> Unit = { _, _ -> },
    private val onMathLabelDeletedByEraser: (String) -> Unit = {},
    private val onTextToolEmptyTap: (Float, Float) -> Unit = { _, _ -> },
    private val onAiCardSelected: (String?) -> Unit = {},
    private val onAiCardTransformed: (PinnedAiNoteCard) -> Unit = {},
    private val onAiCardTransformFinished: (PinnedAiNoteCard, PinnedAiNoteCard) -> Unit = { _, _ -> },
    private val onAiCardDeletedByEraser: (String) -> Unit = {},
    private val onCanvasDrawTouchStart: () -> Unit = {},
    private val onCanvasDrawTouchEnd: () -> Unit = {},
    private val onFloodFillTapped: (Float, Float) -> Unit = { _, _ -> },
    private val onLiquifyDrag: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> },
    private val onPerfMetrics: (CanvasPerfMetrics) -> Unit = {},
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bridge = FocusPenAndroidBridge(this, controller)
    private val renderView = UnifiedCanvasRenderView(context, density, onPerfMetrics)
    val viewportController = CanvasViewportController()

    // Area 2: 4-Layer Input Rejection Filter (strict TOOL_TYPE, 500ms lockout, 3dp/45ms buffer, anti-noise)
    private val inputFilter = InputRejectionFilter(density = density)

    // Area 4A: Persistent Continuous Arc-Length + Catmull-Rom Wet Ink Resampler
    private val wetResampler = ContinuousArcResampler()

    // Area 5: Complete Lasso Selection & Transform State Machine
    private val lassoController = LassoSelectionController()

    private var activeStrokePointerId: Int? = null
    private var activeStrokeStartMs: Long = 0L
    private var activeStrokePageIndex: Int? = null
    private var activeStrokePageBounds: BoundingBox? = null
    private val activeRawPoints = mutableListOf<StrokePoint>()
    private var predictedWorldPoint: Pair<Float, Float>? = null
    private var activeSmudgeColorHex: String? = null
    private var isLiveErasing: Boolean = false
    private var isTouchActive: Boolean = false
    private val activeEraserPoints = ArrayList<StrokePoint>(128)
    private var lastEraseWorldX: Float = Float.NaN
    private var lastEraseWorldY: Float = Float.NaN
    private var lastAppliedCacheSeq: Long = -1L

    // Preserved: Live Shape Snap (450ms hold, 14dp jitter tolerance, live resize/rotate before lift)
    private var pendingHoldRunnable: Runnable? = null
    private var activeSnappedShape: ShapeSnapResult? = null
    private val shapeHoldDetector = ShapeHoldDetector(
        jitterTolerancePx = 14f * density,
        minArcLengthPx = 24f * density,
        holdDelayMs = 450L,
        scheduleTimer = { delayMs, onFire ->
            pendingHoldRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable { onFire() }
            pendingHoldRunnable = r
            mainHandler.postDelayed(r, delayMs)
        },
        cancelTimer = {
            pendingHoldRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingHoldRunnable = null
        },
    )

    // Interactive MathResultObject transform gesture state
    private enum class LabelTransformOp { NONE, MOVE, RESIZE, ROTATE }
    private var activeLabelOp: LabelTransformOp = LabelTransformOp.NONE
    private var activeLabelSnapshot: CanvasTextLabelEntity? = null
    private var latestLabelDuringDrag: CanvasTextLabelEntity? = null
    private var labelDragStartWorldX: Float = 0f
    private var labelDragStartWorldY: Float = 0f

    // Interactive AI Note Card transform gesture state
    private enum class AiCardTransformOp { NONE, MOVE, RESIZE_TL, RESIZE_TR, RESIZE_BR, RESIZE_BL, RESIZE_RIGHT, RESIZE_BOTTOM }
    private var activeAiCardOp: AiCardTransformOp = AiCardTransformOp.NONE
    private var activeAiCardSnapshot: PinnedAiNoteCard? = null
    private var latestAiCardDuringDrag: PinnedAiNoteCard? = null
    private var aiCardDragStartWorldX: Float = 0f
    private var aiCardDragStartWorldY: Float = 0f

    // Smart Tape tap & long-press state
    private var tapeTapDownX: Float = 0f
    private var tapeTapDownY: Float = 0f
    private var tapeTapDownMs: Long = 0L
    private var pendingTapeLongPress: Runnable? = null
    private var tapeLongPressFired: Boolean = false

    // Multi-touch navigation & transform state machine
    private enum class TouchMode {
        NONE,
        DRAWING,
        ONE_FINGER_PAN,
        TWO_FINGER_TRANSFORM,
        LABEL_TRANSFORM,
        AI_CARD_TRANSFORM,
        LASSO_TRANSFORM,
    }
    private var touchMode: TouchMode = TouchMode.NONE
    private var lastPanX: Float = 0f
    private var lastPanY: Float = 0f
    private var oneFingerStartX: Float = 0f
    private var oneFingerStartY: Float = 0f
    private var oneFingerDownMs: Long = 0L
    private var prevTwoFingerFocusX: Float = 0f
    private var prevTwoFingerFocusY: Float = 0f
    private var prevTwoFingerSpan: Float = 0f
    private var prevTwoFingerAngleDeg: Float = 0f
    private var multiTapDownMs: Long = 0L
    private var multiTapMaxPointers: Int = 0
    private var multiTapTotalMovementPx: Float = 0f
    private var velocityTracker: VelocityTracker? = null
    private var lastFlingFrameNanos: Long = 0L
    private val flingRunnable = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dt = ((now - lastFlingFrameNanos) / 1_000_000_000.0f).coerceIn(0.001f, 0.05f)
            lastFlingFrameNanos = now
            if (viewportController.stepFling(dt)) {
                syncRenderViewport()
                postOnAnimation(this)
            }
        }
    }

    var documentMode: DocumentMode = DocumentMode.SKETCH
        set(value) {
            if (field != value) {
                renderView.invalidateTileCacheAll()
            }
            field = value
            viewportController.updateConstraints(
                ViewportConstraints.forMode(value, controller.getSettings().allowCanvasRotation),
            )
            renderView.documentMode = value
            renderView.invalidate()
        }

    var notebookPages: List<NotebookPage> = emptyList()
        set(value) {
            field = value
            renderView.notebookPages = value
            renderView.invalidate()
        }

    var activeBrushPreset: BrushPreset = BrushEngine.defaultPreset(BrushTool.TECHNICAL_PEN)
    var activeToolConfig: ToolConfig = ProBrushEngine.defaultToolConfig(BrushTool.TECHNICAL_PEN)
    var activeColorHex: String = "#F8FAFCFF"
    var activeLayerId: String = "lyr_main"
    var eyedropperActive: Boolean = false
    var highlighterAutoStraight: Boolean = false
    var shapeSnapEnabled: Boolean = true
    var scribbleToEraseEnabled: Boolean = false
    var symmetryConfig: SymmetryConfig = SymmetryConfig()
        set(value) {
            field = value
            renderView.symmetryConfig = value
            renderView.invalidate()
        }
    var precisionGuides: PrecisionGuidesState = PrecisionGuidesState()
        set(value) {
            field = value
            renderView.precisionGuides = value
            renderView.invalidate()
        }
    var showPerfHud: Boolean = false
        set(value) {
            field = value
            renderView.trackPerfHud = value
        }

    var selectedStrokeIds: Set<String> = emptySet()
        set(value) {
            field = value
            renderView.selectedStrokeIds = value
            syncLassoSelectionFromState()
            renderView.invalidate()
        }
    var selectedMathLabelId: String? = null
        set(value) {
            field = value
            renderView.selectedMathLabelId = value
            renderView.invalidate()
        }
    var selectedMathLabelIds: Set<String> = emptySet()
        set(value) {
            field = value
            renderView.selectedMathLabelIds = value
            syncLassoSelectionFromState()
            renderView.invalidate()
        }
    var selectedAiCardId: String? = null
        set(value) {
            field = value
            renderView.selectedAiCardId = value
            renderView.invalidate()
        }
    var selectedAiCardIds: Set<String> = emptySet()
        set(value) {
            field = value
            renderView.selectedAiCardIds = value
            syncLassoSelectionFromState()
            renderView.invalidate()
        }
    var smartTapes: List<SmartTapeBlock> = emptyList()
        set(value) {
            field = value
            renderView.smartTapes = value
            renderView.invalidate()
        }
    var canvasTextLabels: List<CanvasTextLabelEntity> = emptyList()
        set(value) {
            field = value
            renderView.canvasTextLabels = value
            if (lassoController.hasSelection && !lassoController.isTransforming) {
                syncLassoSelectionFromState()
            }
            renderView.invalidate()
        }
    var pinnedAiCards: List<PinnedAiNoteCard> = emptyList()
        set(value) {
            field = value
            renderView.pinnedAiCards = value
            if (lassoController.hasSelection && !lassoController.isTransforming) {
                syncLassoSelectionFromState()
            }
            renderView.invalidate()
        }
    var importedPdfPath: String? = null
        set(value) {
            if (field == value) return
            field = value
            renderView.loadPdfFirstPage(value)
            renderView.invalidate()
        }
    var rulerState: RulerState = RulerState()
        set(value) {
            field = value
            renderView.rulerState = value
            renderView.invalidate()
        }
    var gridConfig: GridConfig = GridConfig()
        set(value) {
            field = value
            renderView.gridConfig = value
            renderView.invalidate()
        }
    var isDarkMode: Boolean = true
        set(value) {
            field = value
            renderView.isDarkMode = value
            renderView.invalidate()
        }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        addView(renderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun applyExternalViewport(next: CameraViewport) {
        if (next != viewportController.viewport) {
            viewportController.setViewport(next)
            renderView.viewport = viewportController.viewport
            renderView.rotationDegrees = viewportController.rotationDegrees
            renderView.invalidate()
        }
    }

    fun applyCacheMutation(mutation: CanvasCacheMutation) {
        if (mutation.seq == lastAppliedCacheSeq) return
        lastAppliedCacheSeq = mutation.seq
        when (mutation) {
            is CanvasCacheMutation.IncrementalCommit -> {
                renderView.commitStrokesIncremental(mutation.strokes)
            }
            is CanvasCacheMutation.InvalidateRegion -> {
                if (mutation.invalidatedStrokeIds.isNotEmpty()) {
                    renderView.invalidateStrokesGeometry(mutation.invalidatedStrokeIds)
                }
                renderView.invalidateTileBounds(mutation.bounds, mutation.layerId)
            }
            is CanvasCacheMutation.InvalidateAll -> {
                renderView.invalidateTileCacheAll()
            }
        }
    }

    fun updateSceneContent(
        layers: List<CanvasLayer>,
        rTree: SpatialRTree<VectorStroke>,
        clearPathCache: Boolean = false,
    ) {
        if (clearPathCache) {
            renderView.clearPathCache()
            renderView.invalidateTileCacheAll()
        }
        renderView.updateLayers(layers)
        renderView.rTree = rTree
        if (lassoController.hasSelection && !lassoController.isTransforming) {
            syncLassoSelectionFromState()
        }
        renderView.invalidate()
    }

    private fun syncLassoSelectionFromState() {
        if (lassoController.isTransforming) return
        val sIds = selectedStrokeIds
        val lIds = selectedMathLabelIds
        val aIds = selectedAiCardIds
        if (sIds.isEmpty() && lIds.isEmpty() && aIds.isEmpty()) {
            lassoController.clearSelection()
            renderView.lassoSelectionBounds = null
            return
        }
        var unionBox: BoundingBox? = null
        for (id in sIds) {
            val s = strokeLookup(id) ?: continue
            val b = s.bbox.expandBy((s.baseWidth * 0.5f).coerceAtLeast(4f))
            unionBox = unionBox?.union(b) ?: b
        }
        for (lbl in canvasTextLabels) {
            if (lbl.id in lIds) {
                val b = lbl.worldBoundingBox()
                unionBox = unionBox?.union(b) ?: b
            }
        }
        for (card in visibleAiCards()) {
            if (card.cardId in aIds) {
                val b = card.worldBoundingBox()
                unionBox = unionBox?.union(b) ?: b
            }
        }
        lassoController.setSelection(unionBox, sIds, lIds, aIds)
        renderView.lassoSelectionBounds = unionBox
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val actionMasked = event.actionMasked
        val actionIdx = event.actionIndex
        val primaryToolType = event.getToolType(actionIdx)
        val primaryKind = mapMotionToolType(primaryToolType)
        val isStylusEvent = primaryKind == PointerKind.STYLUS || primaryKind == PointerKind.STYLUS_ERASER

        // Layer 2: Record stylus activity timestamp for 500ms Stylus Proximity Lockout
        if (isStylusEvent) {
            inputFilter.recordStylusActivity(event.eventTime)
        }

        // Layer 1B: Mandatory Android 13+ FLAG_CANCELED palm-rejection check on UP / POINTER_UP / CANCEL / any action
        val isCanceledFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0
        if (isCanceledFlag || actionMasked == MotionEvent.ACTION_CANCEL) {
            cancelActiveStrokeOrErase()
            cancelTapeLongPress()
            if (touchMode == TouchMode.LASSO_TRANSFORM) abortLassoTransform()
            inputFilter.resetStrokeState()
            resetTouchMode()
            return true
        }

        if (eyedropperActive && (actionMasked == MotionEvent.ACTION_DOWN || actionMasked == MotionEvent.ACTION_MOVE)) {
            sampleColorAtScreenPoint(event.getX(actionIdx), event.getY(actionIdx))
            return true
        }

        // Reject large palm contacts immediately before any gesture/transform
        if (inputFilter.isPalmContact(primaryKind, event.getTouchMajor(actionIdx), event.getSize(actionIdx))) {
            if (touchMode == TouchMode.DRAWING && activeStrokePointerId == event.getPointerId(actionIdx)) {
                cancelActiveStrokeOrErase()
                resetTouchMode()
            }
            return true
        }

        // Active Lasso Transform gesture (MOVING / SCALING / ROTATING)
        if (touchMode == TouchMode.LASSO_TRANSFORM) {
            handleLassoTransformEvent(event)
            return true
        }

        // Active AI Note Card handle drag
        if (touchMode == TouchMode.AI_CARD_TRANSFORM) {
            handleAiCardTransformEvent(event)
            return true
        }

        // Active MathResultObject handle drag
        if (touchMode == TouchMode.LABEL_TRANSFORM) {
            handleLabelTransformEvent(event)
            return true
        }

        // Multi-finger (2+) ALWAYS drives Pinch-Zoom, Pan, 2-finger Undo, 3-finger Redo
        // AND discards any speculative buffered touch with ZERO dots left behind!
        if (event.pointerCount >= 2 || touchMode == TouchMode.TWO_FINGER_TRANSFORM) {
            if (inputFilter.onMultiTouchStarted() is InputFilterResult.CancelAndDiscard || touchMode == TouchMode.DRAWING) {
                cancelActiveStrokeOrErase()
            }
            cancelTapeLongPress()
            handleMultiFingerEvent(event)
            return true
        }

        // Priority Hit-Testing on ACTION_DOWN:
        // 1. Active Lasso Selection handles / interior (handles > rotate > inside > outside deselect)
        if (actionMasked == MotionEvent.ACTION_DOWN && event.pointerCount == 1) {
            val isLassoTool = activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO
            if (lassoController.hasSelection && (isLassoTool || !isEraserTool(activeBrushPreset.tool))) {
                val (wx, wy) = viewportController.screenToWorld(event.x, event.y)
                val downRes = lassoController.onActionDown(wx, wy, viewportController.viewport.zoom, density)
                when (downRes) {
                    is LassoDownResult.StartedTransform -> {
                        startLiveLassoTransform()
                        return true
                    }
                    is LassoDownResult.Deselected -> {
                        renderView.lassoSelectionBounds = null
                        onLassoSelectionChanged(emptySet(), emptySet(), emptySet())
                        if (isLassoTool) {
                            // Confirm & stay IDLE on tap outside (user can tap again to draw a new Lasso loop)
                            return true
                        }
                        // If using a brush/pen, fall through cleanly so user can immediately draw!
                    }
                    is LassoDownResult.StartNewLoop -> Unit
                }
            }

            if (!isEraserTool(activeBrushPreset.tool) && !isLassoTool) {
                if (tryStartSelectedAiCardTransform(event.x, event.y)) return true
                if (tryStartSelectedLabelHandleTransform(event.x, event.y)) return true
            }
        }

        val settings = controller.getSettings()
        val drawWithFingers = settings.fingerInputMode == FingerInputMode.DRAW_WITH_FINGER

        // Layer 1A: Strict TOOL_TYPE gate for drawing pipeline
        if (isStylusEvent && activeBrushPreset.tool != BrushTool.HAND_PAN) {
            viewportController.stopFling()
            handleFilteredDrawingEvent(event, isStylus = true, drawWithFingers = drawWithFingers)
            return true
        }

        if (drawWithFingers && primaryKind == PointerKind.FINGER && activeBrushPreset.tool != BrushTool.HAND_PAN) {
            // Layer 2: 500ms Stylus Proximity Lockout blocks finger drawing even if drawWithFingers == true!
            if (inputFilter.isStylusProximityLocked(event.eventTime)) {
                return true
            }
            viewportController.stopFling()
            handleFilteredDrawingEvent(event, isStylus = false, drawWithFingers = true)
            return true
        }

        // Non-drawing finger / Hand tool pan & tap selection
        val allowOneFingerPan = activeBrushPreset.tool == BrushTool.HAND_PAN ||
            (primaryKind == PointerKind.FINGER && settings.fingerInputMode == FingerInputMode.PAN_CANVAS)
        if (allowOneFingerPan) {
            handleSinglePointerPanOrObjectTap(event)
            return true
        }

        if (actionMasked == MotionEvent.ACTION_UP && primaryKind == PointerKind.FINGER) {
            findAiCardAtScreen(event.x, event.y)?.let { onAiCardSelected(it.cardId); return true }
            findMathLabelAtScreen(event.x, event.y)?.let { onMathLabelSelected(it.id); return true }
            if (documentMode == DocumentMode.NOTEBOOK) {
                findSmartTapeAtScreen(event.x, event.y)?.let { onSmartTapeTapped(it) }
            }
        }
        return true
    }

    // =========================================================================
    // AREA 5: LASSO LIVE 120Hz MATRIX PREVIEW & ATOMIC COMMIT
    // =========================================================================
    private fun startLiveLassoTransform() {
        touchMode = TouchMode.LASSO_TRANSFORM
        onCanvasDrawTouchStart()
        val sIds = lassoController.selectedStrokeIds
        val previewList = ArrayList<VectorStroke>(sIds.size + 4)
        for (id in sIds) {
            strokeLookup(id)?.let { if (!it.isEraserMask) previewList.add(it) }
        }
        val attachedMasks = attachedMasksLookup(sIds)
        previewList.addAll(attachedMasks)
        previewList.sortWith(compareBy<VectorStroke> { it.orderIndex }.thenBy { it.createdAt })
        renderView.lassoPreviewStrokes = previewList
        renderView.lassoPreviewHasMasks = attachedMasks.isNotEmpty()
        renderView.lassoExcludedStrokeIds = sIds
        renderView.lassoLiveTransform = lassoController.liveTransform
        renderView.lassoIsRotating = lassoController.state == LassoState.ROTATING
        // Evict ONLY tiles intersecting selected strokes so dry tiles hide them during live Matrix drag
        lassoController.selectionBounds?.let { bounds ->
            renderView.invalidateTileBounds(bounds.expandBy(32f), layerId = null)
        }
        renderView.invalidate()
    }

    private fun handleLassoTransformEvent(event: MotionEvent) {
        val (wx, wy) = viewportController.screenToWorld(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val pageBounds = if (documentMode == DocumentMode.NOTEBOOK) {
                    val b = lassoController.selectionBounds
                    if (b != null) {
                        NotebookPageLayout.findPageContaining(notebookPages, b.centerX, b.centerY)?.second
                            ?: NotebookPageLayout.allPageBounds(notebookPages).firstOrNull()?.second
                    } else null
                } else null
                val nextTransform = lassoController.onActionMove(wx, wy, clampPageBounds = pageBounds)
                renderView.lassoLiveTransform = nextTransform
                renderView.lassoIsRotating = lassoController.state == LassoState.ROTATING
                renderView.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val oldBounds = lassoController.selectionBounds
                val sIds = lassoController.selectedStrokeIds
                val lIds = lassoController.selectedLabelIds
                val aIds = lassoController.selectedAiCardIds
                val committed = lassoController.onActionUp()
                val newBounds = lassoController.selectionBounds

                if (!committed.isIdentity) {
                    // Step 1: Purge stale cached Path / Capsules / ResampledPoints for ALL transformed strokes & masks!
                    val attachedMaskIds = attachedMasksLookup(sIds).map { it.strokeId }.toSet()
                    renderView.invalidateStrokesGeometry(sIds + attachedMaskIds)
                    // Step 2: Bake coordinates synchronously in memory + R-Tree + kick off Room DB persistence FIRST!
                    onLassoTransformCommitted(sIds, lIds, aIds, committed)
                    // Step 3: Invalidate BOTH old and new selection bounds immediately so tiles redraw at NEW coords!
                    val unionDirty = when {
                        oldBounds != null && newBounds != null -> oldBounds.union(newBounds)
                        oldBounds != null -> oldBounds
                        else -> newBounds
                    }
                    if (unionDirty != null) {
                        renderView.invalidateTileBounds(unionDirty.expandBy(48f), layerId = null)
                    }
                } else if (oldBounds != null) {
                    renderView.invalidateTileBounds(oldBounds.expandBy(32f), layerId = null)
                }

                // Step 4: ONLY AFTER baking & invalidating, clear preview transform & update selection box!
                renderView.lassoExcludedStrokeIds = emptySet()
                renderView.lassoPreviewStrokes = emptyList()
                renderView.lassoPreviewHasMasks = false
                renderView.lassoLiveTransform = LassoTransform.IDENTITY
                renderView.lassoIsRotating = false
                renderView.lassoSelectionBounds = newBounds
                touchMode = TouchMode.NONE
                onCanvasDrawTouchEnd()
                renderView.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> abortLassoTransform()
        }
    }

    private fun abortLassoTransform() {
        val oldBounds = lassoController.selectionBounds
        lassoController.onActionUp()
        renderView.lassoExcludedStrokeIds = emptySet()
        renderView.lassoPreviewStrokes = emptyList()
        renderView.lassoPreviewHasMasks = false
        renderView.lassoLiveTransform = LassoTransform.IDENTITY
        renderView.lassoIsRotating = false
        touchMode = TouchMode.NONE
        if (oldBounds != null) {
            renderView.invalidateTileBounds(oldBounds.expandBy(32f), layerId = null)
        }
        renderView.invalidate()
    }

    // =========================================================================
    // AREA 2 + 4A: 4-LAYER FILTERED DRAWING & ERASER PIPELINE (WITH FULL HISTORY)
    // =========================================================================
    private fun handleFilteredDrawingEvent(
        event: MotionEvent,
        isStylus: Boolean,
        drawWithFingers: Boolean,
    ) {
        val pointerIdx = if (activeStrokePointerId != null) {
            event.findPointerIndex(activeStrokePointerId!!).takeIf { it >= 0 } ?: event.actionIndex
        } else {
            event.actionIndex
        }
        val pointerId = event.getPointerId(pointerIdx)
        val kind = mapMotionToolType(event.getToolType(pointerIdx))
        val sx = event.getX(pointerIdx)
        val sy = event.getY(pointerIdx)

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tapeTapDownX = sx; tapeTapDownY = sy; tapeTapDownMs = event.eventTime; tapeLongPressFired = false
            if (documentMode == DocumentMode.NOTEBOOK && !isEraserTool(activeBrushPreset.tool)) {
                findSmartTapeAtScreen(sx, sy)?.let { armTapeLongPress(it, sx, sy) }
            }
        } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (hypot(sx - tapeTapDownX, sy - tapeTapDownY) > 12f * density) {
                cancelTapeLongPress()
            }
        }

        val isCanceledFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0

        if (isStylus) {
            val actions = bridge.onTouchEvent(event)
            if (actions.isNotEmpty()) onPenActions(actions)
            val touchMajor = event.getTouchMajor(pointerIdx)
            val touchSize = event.getSize(pointerIdx)
            // Keep raw pressure from hardware MotionEvent for Layer 4 micro-tap check
            var histIdx = 0
            for (action in actions) {
                when (action) {
                    is PenAction.StrokeStart -> {
                        val rawP = event.getPressure(pointerIdx)
                        dispatchThroughFilter(
                            FilterTouchSample(
                                pointerId = pointerId,
                                pointerKind = kind,
                                phase = PointerPhase.DOWN,
                                screenX = action.x,
                                screenY = action.y,
                                rawPressure = rawP,
                                mappedPressure = action.mappedPressure,
                                tiltRadians = action.tiltRadians,
                                orientationRadians = action.orientationRadians,
                                timestampMs = action.timestampMs,
                                pointerCount = event.pointerCount,
                                touchMajorPx = touchMajor,
                                touchSize = touchSize,
                                isCanceledFlag = isCanceledFlag,
                            ),
                            drawWithFingers = drawWithFingers,
                        )
                    }
                    is PenAction.StrokeMove -> {
                        val rawP = if (histIdx < event.historySize) {
                            event.getHistoricalPressure(pointerIdx, histIdx++)
                        } else {
                            event.getPressure(pointerIdx)
                        }
                        dispatchThroughFilter(
                            FilterTouchSample(
                                pointerId = pointerId,
                                pointerKind = kind,
                                phase = PointerPhase.MOVE,
                                screenX = action.x,
                                screenY = action.y,
                                rawPressure = rawP,
                                mappedPressure = action.mappedPressure,
                                tiltRadians = action.tiltRadians,
                                orientationRadians = action.orientationRadians,
                                timestampMs = action.timestampMs,
                                pointerCount = event.pointerCount,
                                touchMajorPx = touchMajor,
                                touchSize = touchSize,
                                isCanceledFlag = isCanceledFlag,
                                predictedX = action.predictedX,
                                predictedY = action.predictedY,
                            ),
                            drawWithFingers = drawWithFingers,
                        )
                    }
                    is PenAction.StrokeEnd -> {
                        dispatchThroughFilter(
                            FilterTouchSample(
                                pointerId = pointerId,
                                pointerKind = kind,
                                phase = PointerPhase.UP,
                                screenX = action.x,
                                screenY = action.y,
                                rawPressure = event.getPressure(pointerIdx),
                                mappedPressure = controller.mapPressure(event.getPressure(pointerIdx)),
                                tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                                orientationRadians = event.getOrientation(pointerIdx),
                                timestampMs = action.timestampMs,
                                pointerCount = event.pointerCount,
                                touchMajorPx = touchMajor,
                                touchSize = touchSize,
                                isCanceledFlag = isCanceledFlag,
                            ),
                            drawWithFingers = drawWithFingers,
                        )
                    }
                    is PenAction.StrokeCancel -> {
                        inputFilter.resetStrokeState()
                        cancelActiveStrokeOrErase()
                        touchMode = TouchMode.NONE
                    }
                    else -> Unit
                }
            }
            return
        }

        // Finger drawing path (ONLY reachable when drawWithFingers == true & outside 500ms stylus lockout)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val rawP = event.getPressure(pointerIdx)
                dispatchThroughFilter(
                    FilterTouchSample(
                        pointerId = pointerId,
                        pointerKind = kind,
                        phase = PointerPhase.DOWN,
                        screenX = sx,
                        screenY = sy,
                        rawPressure = rawP,
                        mappedPressure = rawP.takeIf { it > 0.05f } ?: 0.65f,
                        tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                        orientationRadians = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx),
                        timestampMs = event.eventTime,
                        pointerCount = event.pointerCount,
                        touchMajorPx = event.getTouchMajor(pointerIdx),
                        touchSize = event.getSize(pointerIdx),
                        isCanceledFlag = isCanceledFlag,
                    ),
                    drawWithFingers = drawWithFingers,
                )
            }
            MotionEvent.ACTION_MOVE -> {
                // Read ALL historical points BEFORE current point (Area 4A requirement)
                for (h in 0 until event.historySize) {
                    val hp = event.getHistoricalPressure(pointerIdx, h)
                    dispatchThroughFilter(
                        FilterTouchSample(
                            pointerId = pointerId,
                            pointerKind = kind,
                            phase = PointerPhase.MOVE,
                            screenX = event.getHistoricalX(pointerIdx, h),
                            screenY = event.getHistoricalY(pointerIdx, h),
                            rawPressure = hp,
                            mappedPressure = hp.takeIf { it > 0.05f } ?: 0.65f,
                            tiltRadians = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIdx, h),
                            orientationRadians = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx, h),
                            timestampMs = event.getHistoricalEventTime(h),
                            pointerCount = event.pointerCount,
                            touchMajorPx = event.getHistoricalTouchMajor(pointerIdx, h),
                            touchSize = event.getHistoricalSize(pointerIdx, h),
                            isCanceledFlag = isCanceledFlag,
                        ),
                        drawWithFingers = drawWithFingers,
                    )
                }
                val rawP = event.getPressure(pointerIdx)
                dispatchThroughFilter(
                    FilterTouchSample(
                        pointerId = pointerId,
                        pointerKind = kind,
                        phase = PointerPhase.MOVE,
                        screenX = sx,
                        screenY = sy,
                        rawPressure = rawP,
                        mappedPressure = rawP.takeIf { it > 0.05f } ?: 0.65f,
                        tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                        orientationRadians = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx),
                        timestampMs = event.eventTime,
                        pointerCount = event.pointerCount,
                        touchMajorPx = event.getTouchMajor(pointerIdx),
                        touchSize = event.getSize(pointerIdx),
                        isCanceledFlag = isCanceledFlag,
                    ),
                    drawWithFingers = drawWithFingers,
                )
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val rawP = event.getPressure(pointerIdx)
                dispatchThroughFilter(
                    FilterTouchSample(
                        pointerId = pointerId,
                        pointerKind = kind,
                        phase = PointerPhase.UP,
                        screenX = sx,
                        screenY = sy,
                        rawPressure = rawP,
                        mappedPressure = rawP.takeIf { it > 0.05f } ?: 0.65f,
                        tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                        orientationRadians = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx),
                        timestampMs = event.eventTime,
                        pointerCount = event.pointerCount,
                        touchMajorPx = event.getTouchMajor(pointerIdx),
                        touchSize = event.getSize(pointerIdx),
                        isCanceledFlag = isCanceledFlag,
                    ),
                    drawWithFingers = drawWithFingers,
                )
            }
            MotionEvent.ACTION_CANCEL -> {
                inputFilter.resetStrokeState()
                cancelActiveStrokeOrErase()
                touchMode = TouchMode.NONE
            }
        }
    }

    private fun dispatchThroughFilter(sample: FilterTouchSample, drawWithFingers: Boolean) {
        when (val result = inputFilter.processSample(sample, drawWithFingers)) {
            InputFilterResult.Rejected -> Unit
            InputFilterResult.Buffered -> {
                // While buffered (< 3dp & < 45ms), show ONLY unified single eraser cursor ring (hide hover!)
                isTouchActive = true
                if (isEraserTool(activeBrushPreset.tool)) {
                    val radiusWorld = (activeToolConfig.thickness * 0.5f).coerceAtLeast(3f)
                    val radiusPx = (radiusWorld * viewportController.viewport.zoom).coerceAtLeast(3f)
                    renderView.activeCursor = ActiveCursorState(
                        screenX = sample.screenX,
                        screenY = sample.screenY,
                        radiusPx = radiusPx,
                        visible = true,
                        isEraser = true,
                        source = CursorSource.TOUCH_ACTIVE,
                    )
                    renderView.invalidate()
                } else if (renderView.activeCursor.visible) {
                    renderView.activeCursor = ActiveCursorState(visible = false, source = CursorSource.NONE)
                    renderView.invalidate()
                }
            }
            is InputFilterResult.EmitSamples -> {
                val samples = result.samples
                if (samples.isEmpty()) return
                if (result.isFirstPromotion) {
                    val first = samples[0]
                    onDrawStart(
                        first.pointerId, first.screenX, first.screenY,
                        first.mappedPressure, first.tiltRadians, first.orientationRadians, first.timestampMs,
                    )
                    for (i in 1 until samples.size) {
                        val s = samples[i]
                        onDrawMove(
                            s.screenX, s.screenY, s.mappedPressure,
                            s.tiltRadians, s.orientationRadians, s.timestampMs,
                            s.predictedX, s.predictedY,
                        )
                    }
                } else {
                    for (i in samples.indices) {
                        val s = samples[i]
                        onDrawMove(
                            s.screenX, s.screenY, s.mappedPressure,
                            s.tiltRadians, s.orientationRadians, s.timestampMs,
                            s.predictedX, s.predictedY,
                        )
                    }
                }
            }
            is InputFilterResult.CommitStroke -> {
                val trailing = result.trailingSamples
                if (touchMode != TouchMode.DRAWING && trailing.isNotEmpty()) {
                    // Intentional stylus dot (e.g. dot on 'i' or period '.') promoted cleanly on UP!
                    val first = trailing[0]
                    onDrawStart(
                        first.pointerId, first.screenX, first.screenY,
                        first.mappedPressure, first.tiltRadians, first.orientationRadians, first.timestampMs,
                    )
                    for (i in 1 until trailing.size) {
                        val s = trailing[i]
                        onDrawMove(
                            s.screenX, s.screenY, s.mappedPressure,
                            s.tiltRadians, s.orientationRadians, s.timestampMs,
                            null, null,
                        )
                    }
                } else if (trailing.isNotEmpty()) {
                    val last = trailing.last()
                    onDrawMove(
                        last.screenX, last.screenY, last.mappedPressure,
                        last.tiltRadians, last.orientationRadians, last.timestampMs,
                        null, null,
                    )
                }
                val endPt = trailing.lastOrNull() ?: sample
                onDrawEnd(endPt.screenX, endPt.screenY, endPt.timestampMs)
            }
            InputFilterResult.CancelAndDiscard -> {
                cancelActiveStrokeOrErase()
                touchMode = TouchMode.NONE
            }
        }
    }

    private fun mapMotionToolType(toolType: Int): PointerKind = when (toolType) {
        MotionEvent.TOOL_TYPE_STYLUS -> PointerKind.STYLUS
        MotionEvent.TOOL_TYPE_ERASER -> PointerKind.STYLUS_ERASER
        MotionEvent.TOOL_TYPE_FINGER -> PointerKind.FINGER
        MotionEvent.TOOL_TYPE_MOUSE -> PointerKind.MOUSE
        else -> PointerKind.PALM
    }

    // --- Interactive AI Note Card Hit-Test, Drag-Move & Corner/Edge Resize ---
    private fun isAiNotesLayerVisible(): Boolean =
        renderView.layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.visible ?: true

    private fun visibleAiCards(): List<PinnedAiNoteCard> =
        if (isAiNotesLayerVisible()) pinnedAiCards else emptyList()

    private fun findAiCardAtScreen(screenX: Float, screenY: Float): PinnedAiNoteCard? {
        val cards = visibleAiCards()
        if (cards.isEmpty()) return null
        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
        val pad = 12f / viewportController.viewport.zoom.coerceAtLeast(0.2f)
        return cards.lastOrNull { it.worldBoundingBox().expandBy(pad).contains(wx, wy) }
    }

    private fun tryStartSelectedAiCardTransform(screenX: Float, screenY: Float): Boolean {
        val selId = selectedAiCardId ?: return false
        val card = visibleAiCards().firstOrNull { it.cardId == selId } ?: return false
        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
        val box = card.worldBoundingBox()
        val handleRadius = 24f / viewportController.viewport.zoom.coerceAtLeast(0.2f)

        if (!card.isCollapsed) {
            val op = when {
                hypot(wx - box.minX, wy - box.minY) <= handleRadius -> AiCardTransformOp.RESIZE_TL
                hypot(wx - box.maxX, wy - box.minY) <= handleRadius -> AiCardTransformOp.RESIZE_TR
                hypot(wx - box.maxX, wy - box.maxY) <= handleRadius -> AiCardTransformOp.RESIZE_BR
                hypot(wx - box.minX, wy - box.maxY) <= handleRadius -> AiCardTransformOp.RESIZE_BL
                hypot(wx - box.maxX, wy - box.centerY) <= handleRadius -> AiCardTransformOp.RESIZE_RIGHT
                hypot(wx - box.centerX, wy - box.maxY) <= handleRadius -> AiCardTransformOp.RESIZE_BOTTOM
                else -> null
            }
            if (op != null) {
                touchMode = TouchMode.AI_CARD_TRANSFORM
                activeAiCardOp = op
                activeAiCardSnapshot = card
                latestAiCardDuringDrag = card
                aiCardDragStartWorldX = wx
                aiCardDragStartWorldY = wy
                return true
            }
        }

        if (box.expandBy(handleRadius * 0.35f).contains(wx, wy)) {
            touchMode = TouchMode.AI_CARD_TRANSFORM
            activeAiCardOp = AiCardTransformOp.MOVE
            activeAiCardSnapshot = card
            latestAiCardDuringDrag = card
            aiCardDragStartWorldX = wx
            aiCardDragStartWorldY = wy
            return true
        }
        return false
    }

    private fun handleAiCardTransformEvent(event: MotionEvent) {
        val snap = activeAiCardSnapshot ?: run { resetTouchMode(); return }
        val (wx, wy) = viewportController.screenToWorld(event.x, event.y)
        val dx = wx - aiCardDragStartWorldX
        val dy = wy - aiCardDragStartWorldY
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val invScale = 1f / snap.scale.coerceAtLeast(0.2f)
                var next = when (activeAiCardOp) {
                    AiCardTransformOp.MOVE -> snap.copy(
                        cardX = snap.cardX + dx,
                        cardY = snap.cardY + dy,
                    )
                    AiCardTransformOp.RESIZE_BR -> snap.copy(
                        width = (snap.width + dx * invScale).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH),
                        height = (snap.height + dy * invScale).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT),
                    )
                    AiCardTransformOp.RESIZE_TR -> {
                        val nextH = (snap.height - dy * invScale).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT)
                        val appliedDy = (snap.height - nextH) * snap.scale
                        snap.copy(
                            cardY = snap.cardY + appliedDy,
                            width = (snap.width + dx * invScale).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH),
                            height = nextH,
                        )
                    }
                    AiCardTransformOp.RESIZE_BL -> {
                        val nextW = (snap.width - dx * invScale).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH)
                        val appliedDx = (snap.width - nextW) * snap.scale
                        snap.copy(
                            cardX = snap.cardX + appliedDx,
                            width = nextW,
                            height = (snap.height + dy * invScale).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT),
                        )
                    }
                    AiCardTransformOp.RESIZE_TL -> {
                        val nextW = (snap.width - dx * invScale).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH)
                        val nextH = (snap.height - dy * invScale).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT)
                        snap.copy(
                            cardX = snap.cardX + (snap.width - nextW) * snap.scale,
                            cardY = snap.cardY + (snap.height - nextH) * snap.scale,
                            width = nextW,
                            height = nextH,
                        )
                    }
                    AiCardTransformOp.RESIZE_RIGHT -> snap.copy(
                        width = (snap.width + dx * invScale).coerceIn(PinnedAiNoteCard.MIN_WIDTH, PinnedAiNoteCard.MAX_WIDTH),
                    )
                    AiCardTransformOp.RESIZE_BOTTOM -> snap.copy(
                        height = (snap.height + dy * invScale).coerceIn(PinnedAiNoteCard.MIN_HEIGHT, PinnedAiNoteCard.MAX_HEIGHT),
                    )
                    AiCardTransformOp.NONE -> snap
                }
                if (documentMode == DocumentMode.NOTEBOOK) {
                    val pageBounds = NotebookPageLayout.pageBounds(notebookPages, next.pageIndex)
                        ?: NotebookPageLayout.allPageBounds(notebookPages).firstOrNull()?.second
                    if (pageBounds != null) {
                        next = next.clampedInside(pageBounds)
                    }
                }
                latestAiCardDuringDrag = next
                onAiCardTransformed(next)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val finalState = latestAiCardDuringDrag
                if (finalState != null && finalState != snap) {
                    onAiCardTransformFinished(snap, finalState)
                }
                activeAiCardOp = AiCardTransformOp.NONE
                activeAiCardSnapshot = null
                latestAiCardDuringDrag = null
                touchMode = TouchMode.NONE
            }
        }
    }

    // --- Interactive MathResultObject Hit-Test & Transform ---
    private fun findMathLabelAtScreen(screenX: Float, screenY: Float): CanvasTextLabelEntity? {
        if (canvasTextLabels.isEmpty()) return null
        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
        val pad = 14f / viewportController.viewport.zoom.coerceAtLeast(0.2f)
        return canvasTextLabels.lastOrNull { it.worldBoundingBox().expandBy(pad).contains(wx, wy) }
    }

    private fun tryStartSelectedLabelHandleTransform(screenX: Float, screenY: Float): Boolean {
        val selId = selectedMathLabelId ?: return false
        val lbl = canvasTextLabels.firstOrNull { it.id == selId } ?: return false
        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
        val box = lbl.worldBoundingBox()
        val handleRadius = 22f / viewportController.viewport.zoom.coerceAtLeast(0.2f)

        val rotHandleX = box.centerX
        val rotHandleY = box.minY - 30f / viewportController.viewport.zoom.coerceAtLeast(0.2f)
        if (hypot(wx - rotHandleX, wy - rotHandleY) <= handleRadius) {
            touchMode = TouchMode.LABEL_TRANSFORM
            activeLabelOp = LabelTransformOp.ROTATE
            activeLabelSnapshot = lbl
            labelDragStartWorldX = wx
            labelDragStartWorldY = wy
            return true
        }

        val corners = listOf(
            box.minX to box.minY,
            box.maxX to box.minY,
            box.maxX to box.maxY,
            box.minX to box.maxY,
        )
        if (corners.any { (cx, cy) -> hypot(wx - cx, wy - cy) <= handleRadius }) {
            touchMode = TouchMode.LABEL_TRANSFORM
            activeLabelOp = LabelTransformOp.RESIZE
            activeLabelSnapshot = lbl
            labelDragStartWorldX = wx
            labelDragStartWorldY = wy
            return true
        }

        if (box.expandBy(handleRadius * 0.4f).contains(wx, wy)) {
            touchMode = TouchMode.LABEL_TRANSFORM
            activeLabelOp = LabelTransformOp.MOVE
            activeLabelSnapshot = lbl
            labelDragStartWorldX = wx
            labelDragStartWorldY = wy
            return true
        }
        return false
    }

    private fun handleLabelTransformEvent(event: MotionEvent) {
        val snap = activeLabelSnapshot ?: run { resetTouchMode(); return }
        val (wx, wy) = viewportController.screenToWorld(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                var updated = when (activeLabelOp) {
                    LabelTransformOp.MOVE -> snap.copy(
                        worldX = snap.worldX + (wx - labelDragStartWorldX),
                        worldY = snap.worldY + (wy - labelDragStartWorldY),
                    )
                    LabelTransformOp.RESIZE -> {
                        val box = snap.worldBoundingBox()
                        val d0 = hypot(labelDragStartWorldX - box.centerX, labelDragStartWorldY - box.centerY).coerceAtLeast(10f)
                        val d1 = hypot(wx - box.centerX, wy - box.centerY).coerceAtLeast(10f)
                        snap.copy(scale = (snap.scale * (d1 / d0)).coerceIn(0.4f, 4.5f))
                    }
                    LabelTransformOp.ROTATE -> {
                        val box = snap.worldBoundingBox()
                        var deg = Math.toDegrees(atan2((wy - box.centerY).toDouble(), (wx - box.centerX).toDouble())).toFloat() + 90f
                        if (abs(deg) <= 6f) deg = 0f
                        snap.copy(rotationDeg = deg)
                    }
                    LabelTransformOp.NONE -> snap
                }
                if (documentMode == DocumentMode.NOTEBOOK) {
                    val pageBounds = NotebookPageLayout.pageBounds(notebookPages, updated.pageIndex)
                        ?: NotebookPageLayout.allPageBounds(notebookPages).firstOrNull()?.second
                    if (pageBounds != null) {
                        val curBox = updated.worldBoundingBox()
                        val clamped = NotebookPageLayout.computeSafePlacementBounds(curBox, pageBounds, padding = 12f)
                        val baselineOffset = updated.worldY - curBox.minY
                        updated = updated.copy(
                            worldX = clamped.minX + 6f,
                            worldY = clamped.minY + baselineOffset,
                        )
                    }
                }
                latestLabelDuringDrag = updated
                onMathLabelTransformed(updated)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val finalState = latestLabelDuringDrag
                if (finalState != null && finalState != snap) {
                    onMathLabelTransformFinished(snap, finalState)
                }
                activeLabelOp = LabelTransformOp.NONE
                activeLabelSnapshot = null
                latestLabelDuringDrag = null
                touchMode = TouchMode.NONE
            }
        }
    }

    private fun onDrawStart(
        pointerId: Int, screenX: Float, screenY: Float, pressure: Float, tilt: Float, rot: Float, timestampMs: Long,
    ) {
        onCanvasDrawTouchStart()

        if (activeBrushPreset.tool == BrushTool.FLOOD_FILL) {
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            onFloodFillTapped(wx, wy)
            touchMode = TouchMode.NONE
            return
        }

        // Strict NOTEBOOK page boundary check on ACTION_DOWN (SKETCH & DRAWING remain endless)
        var pageIdx: Int? = null
        var pageBounds: BoundingBox? = null
        if (documentMode == DocumentMode.NOTEBOOK) {
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            val hitPage = NotebookPageLayout.findPageContaining(notebookPages, wx, wy)
            val tool = activeBrushPreset.tool
            val isInkOrTapeTool = !isEraserTool(tool) &&
                tool != BrushTool.SEMANTIC_LASSO &&
                tool != BrushTool.TEXT_TOOL &&
                tool != BrushTool.HAND_PAN
            if (hitPage == null) {
                if (isInkOrTapeTool) {
                    cancelActiveStrokeOrErase()
                    touchMode = TouchMode.NONE
                    return
                }
            } else {
                pageIdx = hitPage.first.pageIndex
                pageBounds = hitPage.second
            }
        }

        touchMode = TouchMode.DRAWING
        activeStrokePointerId = pointerId
        activeStrokeStartMs = timestampMs
        activeStrokePageIndex = pageIdx
        activeStrokePageBounds = pageBounds
        renderView.activeWetPageIndex = pageIdx
        activeSnappedShape = null
        activeRawPoints.clear()

        // Two-Phase 120Hz Precision / Whole-Stroke Eraser Session:
        // Phase 1 (DOWN/MOVE): ZERO StrokeSplitter, ZERO DB, sub-0.3ms live CLEAR on active layer tiles!
        isTouchActive = true
        if (isEraserTool(activeBrushPreset.tool)) {
            isLiveErasing = true
            activeEraserPoints.clear()
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            lastEraseWorldX = wx
            lastEraseWorldY = wy
            activeEraserPoints.add(StrokePoint(wx, wy, pressure, tilt, rot, 0L))
            performPhase1LiveEraseSegment(wx, wy, wx, wy)
            return
        }
        // Hide hover cursor cleanly while actively drawing with a brush
        if (renderView.activeCursor.visible) {
            renderView.activeCursor = ActiveCursorState(visible = false, source = CursorSource.NONE)
        }

        isLiveErasing = false
        val firstSample = appendWorldSample(screenX, screenY, pressure, tilt, rot, timestampMs)
        predictedWorldPoint = null

        // Initialize ContinuousArcResampler + O(1) Persistent Wet Bitmap Buffer
        val radius = (activeToolConfig.thickness * 0.5f).coerceAtLeast(0.8f)
        val spacing = ContinuousArcResampler.defaultSpacingFactorFor(activeBrushPreset.tool)
        wetResampler.onDown(firstSample, radius, spacing)

        // Smudge tool samples pigment from the stroke directly underneath start point
        activeSmudgeColorHex = if (activeBrushPreset.tool == BrushTool.SMUDGE_BLEND && activeRawPoints.isNotEmpty()) {
            val p0 = activeRawPoints.first()
            renderView.rTree?.queryPoint(p0.x, p0.y, radius = activeBrushPreset.baseWidth)?.lastOrNull()?.payload?.color
                ?: activeColorHex
        } else {
            null
        }

        val wetColor = activeSmudgeColorHex
            ?: if (activeBrushPreset.tool == BrushTool.CONSTRUCTION_LINE) "#38BDF8CC" else activeColorHex
        if (activeBrushPreset.tool != BrushTool.SEMANTIC_LASSO &&
            activeBrushPreset.tool != BrushTool.SMART_TAPE &&
            activeBrushPreset.tool != BrushTool.LIQUIFY_TOOL &&
            activeBrushPreset.tool != BrushTool.GRADIENT_TOOL
        ) {
            renderView.beginWetBufferStroke(
                tool = activeBrushPreset.tool,
                colorHex = wetColor,
                baseWidth = activeToolConfig.thickness,
                params = activeToolConfig.params,
                notebookClipBounds = if (documentMode == DocumentMode.NOTEBOOK) activeStrokePageBounds else null,
            )
            renderView.appendWetBufferSlice(wetResampler.getEmittedPoints())
        }

        if (canRunShapeSnap()) {
            shapeHoldDetector.onDown(screenX, screenY) { triggerLiveShapeSnap() }
        }
        updateLiveWetInkOverlay()
    }

    private fun onDrawMove(
        screenX: Float, screenY: Float, pressure: Float, tilt: Float, rot: Float, timestampMs: Long, predictedX: Float?, predictedY: Float?,
    ) {
        if (touchMode != TouchMode.DRAWING || activeStrokePointerId == null) return

        // Phase 1 of Two-Phase 120Hz Eraser: sub-0.3ms live visual CLEAR segment, ZERO StrokeSplitter!
        if (isLiveErasing) {
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            val prevX = if (lastEraseWorldX.isFinite()) lastEraseWorldX else wx
            val prevY = if (lastEraseWorldY.isFinite()) lastEraseWorldY else wy
            if (hypot(wx - prevX, wy - prevY) >= 0.5f) {
                activeEraserPoints.add(
                    StrokePoint(wx, wy, pressure, tilt, rot, (timestampMs - activeStrokeStartMs).coerceAtLeast(0L)),
                )
            }
            performPhase1LiveEraseSegment(prevX, prevY, wx, wy)
            lastEraseWorldX = wx
            lastEraseWorldY = wy
            return
        }

        val liveShape = activeSnappedShape
        if (liveShape != null) {
            val (rawWx, rawWy) = viewportController.screenToWorld(screenX, screenY)
            val (wx, wy) = clampIfNotebook(rawWx, rawWy)
            val adjusted = ShapeSnapClassifier.adjustLiveShape(liveShape, wx, wy)
            activeSnappedShape = clampShapeIfNotebook(adjusted)
            renderView.clearWetBufferStroke()
            updateLiveWetInkOverlay()
            return
        }

        val sample = appendWorldSample(screenX, screenY, pressure, tilt, rot, timestampMs)
        val radius = (activeToolConfig.thickness * 0.5f).coerceAtLeast(0.8f)
        val newlyEmitted = wetResampler.onMove(sample, radius)
        if (renderView.wetBufferActive && newlyEmitted.isNotEmpty()) {
            // O(1) Incremental Dab Draw: renders ONLY newly arrived dabs onto activeStrokeBitmap!
            renderView.appendWetBufferSlice(wetResampler.getEmittedPoints())
        }

        if (activeBrushPreset.tool == BrushTool.LIQUIFY_TOOL && activeRawPoints.size >= 2) {
            val p0 = activeRawPoints[activeRawPoints.size - 2]
            val p1 = activeRawPoints.last()
            onLiquifyDrag(p1.x, p1.y, p1.x - p0.x, p1.y - p0.y)
            return
        }
        predictedWorldPoint = if (predictedX != null && predictedY != null) {
            val (pwx, pwy) = viewportController.screenToWorld(predictedX, predictedY)
            clampIfNotebook(pwx, pwy)
        } else {
            null
        }
        if (canRunShapeSnap()) {
            shapeHoldDetector.onMove(screenX, screenY) { triggerLiveShapeSnap() }
        }
        updateLiveWetInkOverlay()
    }

    private fun performPhase1LiveEraseSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
        val radius = (activeToolConfig.thickness * 0.5f).coerceAtLeast(3f)
        val (sx, sy) = viewportController.worldToScreen(x1, y1)
        val radiusPx = (radius * viewportController.viewport.zoom).coerceAtLeast(3f)
        // Single unified active cursor (hover is suppressed while isTouchActive == true)
        renderView.activeCursor = ActiveCursorState(
            screenX = sx,
            screenY = sy,
            radiusPx = radiusPx,
            visible = true,
            isEraser = true,
            source = CursorSource.TOUCH_ACTIVE,
        )

        // Punch a single PorterDuff.Mode.CLEAR segment straight into touched dry tiles (< 0.3ms!)
        // PRECISION mode scopes strictly to `activeLayerId` so live drag is 100% pixel-identical to ACTION_UP!
        val isPrecision = activeBrushPreset.tool == BrushTool.ERASER_PARTIAL ||
            activeBrushPreset.tool == BrushTool.KNEADED_ERASER
        val scopeLayerId = if (isPrecision) activeLayerId else null
        renderView.eraseLiveTileSegment(
            layerId = scopeLayerId,
            x0 = x0,
            y0 = y0,
            x1 = x1,
            y1 = y1,
            radiusWorld = radius,
            softness = activeToolConfig.params.softness,
        )
        renderView.invalidate()
    }

    private fun onDrawEnd(screenX: Float, screenY: Float, timestampMs: Long) {
        isTouchActive = false
        if (isLiveErasing) {
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            if (activeEraserPoints.isEmpty() || hypot(wx - activeEraserPoints.last().x, wy - activeEraserPoints.last().y) >= 0.5f) {
                activeEraserPoints.add(StrokePoint(wx, wy, 0.5f, 0f, 0f, (timestampMs - activeStrokeStartMs).coerceAtLeast(0L)))
            }
            val finalPath = activeEraserPoints.toList()
            val radius = (activeToolConfig.thickness * 0.5f).coerceAtLeast(3f)
            val tool = activeBrushPreset.tool

            isLiveErasing = false
            activeEraserPoints.clear()
            lastEraseWorldX = Float.NaN
            lastEraseWorldY = Float.NaN
            renderView.activeCursor = ActiveCursorState(visible = false, source = CursorSource.NONE)
            activeStrokePointerId = null
            touchMode = TouchMode.NONE
            onCanvasDrawTouchEnd()

            // Phase 2: Non-destructive Ordered Layer Mask Stroke (PRECISION) or Whole-Stroke deletion!
            onErasePathCommitted(finalPath, radius, tool)
            renderView.invalidate()
            return
        }

        if (touchMode != TouchMode.DRAWING && activeRawPoints.isEmpty() && activeSnappedShape == null) {
            cancelActiveStrokeOrErase()
            touchMode = TouchMode.NONE
            return
        }
        shapeHoldDetector.onUpOrCancel()
        cancelTapeLongPress()
        if (tapeLongPressFired) {
            cancelActiveStrokeOrErase(); touchMode = TouchMode.NONE; return
        }

        val dragDist = hypot(screenX - tapeTapDownX, screenY - tapeTapDownY)
        val elapsed = timestampMs - tapeTapDownMs
        if (!isEraserTool(activeBrushPreset.tool) && dragDist < 14f * density && elapsed < 380L) {
            val hitAi = findAiCardAtScreen(screenX, screenY)
            if (hitAi != null) {
                cancelActiveStrokeOrErase(); touchMode = TouchMode.NONE
                onAiCardSelected(hitAi.cardId)
                return
            }
            if (activeBrushPreset.tool == BrushTool.TEXT_TOOL || activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO) {
                val hitLabel = findMathLabelAtScreen(screenX, screenY)
                cancelActiveStrokeOrErase(); touchMode = TouchMode.NONE
                onAiCardSelected(null)
                if (hitLabel != null) {
                    onMathLabelSelected(hitLabel.id)
                } else {
                    onMathLabelSelected(null)
                    if (activeBrushPreset.tool == BrushTool.TEXT_TOOL) {
                        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
                        onTextToolEmptyTap(wx, wy)
                    }
                }
                return
            }
            if (documentMode == DocumentMode.NOTEBOOK) {
                findSmartTapeAtScreen(screenX, screenY)?.let { tape ->
                    cancelActiveStrokeOrErase(); touchMode = TouchMode.NONE
                    onSmartTapeTapped(tape)
                    return
                }
            }
        }

        wetResampler.onUp()
        commitActiveVectorStroke()
        touchMode = TouchMode.NONE
        onCanvasDrawTouchEnd()
    }

    private fun triggerLiveShapeSnap() {
        if (!shapeSnapEnabled || activeRawPoints.size < 8) return
        val zoom = viewportController.viewport.zoom.coerceAtLeast(0.08f)
        val minArcWorld = (24f * density) / zoom
        val closeFloorWorld = (40f * density) / zoom
        val classified = ShapeSnapClassifier.classify(activeRawPoints, minArcWorld, closeFloorWorld) ?: return

        activeSnappedShape = clampShapeIfNotebook(classified)
        predictedWorldPoint = null
        renderView.clearWetBufferStroke()
        if (controller.getSettings().hapticsEnabled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            bridge.triggerHaptic(HapticCue.SHAPE_SNAP)
        }
        updateLiveWetInkOverlay()
    }

    private fun clampIfNotebook(wx: Float, wy: Float): Pair<Float, Float> {
        val bounds = if (documentMode == DocumentMode.NOTEBOOK) activeStrokePageBounds else null
        return if (bounds != null) NotebookPageLayout.clampPointToBounds(wx, wy, bounds) else (wx to wy)
    }

    private fun clampShapeIfNotebook(shape: ShapeSnapResult): ShapeSnapResult {
        val bounds = if (documentMode == DocumentMode.NOTEBOOK) activeStrokePageBounds else null
        if (bounds == null) return shape
        val clampedPts = shape.snappedPoints.map { pt ->
            val (cx, cy) = NotebookPageLayout.clampPointToBounds(pt.x, pt.y, bounds)
            pt.copy(x = cx, y = cy)
        }
        return shape.copy(snappedPoints = clampedPts)
    }

    private fun canRunShapeSnap(): Boolean = shapeSnapEnabled &&
        !isEraserTool(activeBrushPreset.tool) &&
        activeBrushPreset.tool != BrushTool.SEMANTIC_LASSO &&
        activeBrushPreset.tool != BrushTool.SMART_TAPE &&
        activeBrushPreset.tool != BrushTool.HAND_PAN &&
        activeBrushPreset.tool != BrushTool.SMUDGE_BLEND

    private fun handleSinglePointerPanOrObjectTap(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                viewportController.stopFling()
                removeCallbacks(flingRunnable)
                touchMode = TouchMode.ONE_FINGER_PAN
                lastPanX = event.x; lastPanY = event.y
                oneFingerStartX = event.x; oneFingerStartY = event.y
                oneFingerDownMs = event.eventTime
                tapeLongPressFired = false
                if (documentMode == DocumentMode.NOTEBOOK) {
                    findSmartTapeAtScreen(event.x, event.y)?.let { armTapeLongPress(it, event.x, event.y) }
                }
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.ONE_FINGER_PAN) {
                    if (hypot(event.x - oneFingerStartX, event.y - oneFingerStartY) > 12f * density) {
                        cancelTapeLongPress()
                    }
                    val dx = event.x - lastPanX; val dy = event.y - lastPanY
                    lastPanX = event.x; lastPanY = event.y
                    velocityTracker?.addMovement(event)
                    viewportController.panBy(dx, dy)
                    syncRenderViewport()
                }
            }
            MotionEvent.ACTION_UP -> {
                cancelTapeLongPress()
                if (touchMode == TouchMode.ONE_FINGER_PAN && !tapeLongPressFired) {
                    val totalMove = hypot(event.x - oneFingerStartX, event.y - oneFingerStartY)
                    val elapsed = event.eventTime - oneFingerDownMs
                    if (totalMove < 14f * density && elapsed < 380L) {
                        val hitAi = findAiCardAtScreen(event.x, event.y)
                        if (hitAi != null) {
                            onMathLabelSelected(null)
                            onAiCardSelected(hitAi.cardId)
                            resetTouchMode(); return
                        } else if (selectedAiCardId != null) {
                            onAiCardSelected(null)
                        }
                        val hitLabel = findMathLabelAtScreen(event.x, event.y)
                        if (hitLabel != null) {
                            onMathLabelSelected(hitLabel.id)
                            resetTouchMode(); return
                        } else if (selectedMathLabelId != null) {
                            onMathLabelSelected(null)
                        }
                        if (documentMode == DocumentMode.NOTEBOOK) {
                            findSmartTapeAtScreen(event.x, event.y)?.let { tape ->
                                onSmartTapeTapped(tape)
                                resetTouchMode(); return
                            }
                        }
                    }
                    velocityTracker?.let { vt ->
                        vt.addMovement(event); vt.computeCurrentVelocity(1000)
                        viewportController.startFling(vt.xVelocity, vt.yVelocity)
                        lastFlingFrameNanos = System.nanoTime()
                        postOnAnimation(flingRunnable)
                    }
                }
                resetTouchMode()
            }
            MotionEvent.ACTION_CANCEL -> { cancelTapeLongPress(); resetTouchMode() }
        }
    }

    private fun armTapeLongPress(tape: SmartTapeBlock, screenX: Float, screenY: Float) {
        cancelTapeLongPress()
        val r = Runnable {
            tapeLongPressFired = true
            cancelActiveStrokeOrErase()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onSmartTapeLongPressed(tape, screenX, screenY)
        }
        pendingTapeLongPress = r
        mainHandler.postDelayed(r, 420L)
    }

    private fun cancelTapeLongPress() {
        pendingTapeLongPress?.let { mainHandler.removeCallbacks(it) }
        pendingTapeLongPress = null
    }

    private fun findSmartTapeAtScreen(screenX: Float, screenY: Float): SmartTapeBlock? {
        if (documentMode != DocumentMode.NOTEBOOK || smartTapes.isEmpty()) return null
        val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
        return smartTapes.lastOrNull { it.bbox.expandBy(8f).contains(wx, wy) }
    }

    private fun handleMultiFingerEvent(event: MotionEvent) {
        val count = event.pointerCount
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                viewportController.stopFling()
                removeCallbacks(flingRunnable)
                if (touchMode != TouchMode.TWO_FINGER_TRANSFORM) {
                    multiTapDownMs = event.eventTime
                    multiTapTotalMovementPx = 0f
                    multiTapMaxPointers = count
                } else if (count > multiTapMaxPointers) {
                    multiTapMaxPointers = count
                }
                touchMode = TouchMode.TWO_FINGER_TRANSFORM
                if (count >= 2) captureTwoFingerBaseline(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (count >= 2) {
                    val x0 = event.getX(0); val y0 = event.getY(0)
                    val x1 = event.getX(1); val y1 = event.getY(1)
                    val focusX = (x0 + x1) * 0.5f; val focusY = (y0 + y1) * 0.5f
                    val span = hypot(x1 - x0, y1 - y0).coerceAtLeast(10f)
                    val angleDeg = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()

                    val panDx = focusX - prevTwoFingerFocusX; val panDy = focusY - prevTwoFingerFocusY
                    multiTapTotalMovementPx += hypot(panDx, panDy) + abs(span - prevTwoFingerSpan)

                    val scaleFactor = if (prevTwoFingerSpan > 10f) span / prevTwoFingerSpan else 1f
                    var angleDelta = angleDeg - prevTwoFingerAngleDeg
                    if (angleDelta > 180f) angleDelta -= 360f
                    if (angleDelta < -180f) angleDelta += 360f

                    viewportController.zoomAround(scaleFactor, focusX, focusY, panDx, panDy, angleDelta)
                    syncRenderViewport()

                    prevTwoFingerFocusX = focusX; prevTwoFingerFocusY = focusY
                    prevTwoFingerSpan = span; prevTwoFingerAngleDeg = angleDeg
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (count - 1 >= 2) captureTwoFingerBaseline(event)
            MotionEvent.ACTION_UP -> {
                val elapsed = event.eventTime - multiTapDownMs
                val tapSlopPx = 28f * density
                if (multiTapTotalMovementPx <= tapSlopPx && elapsed <= FocusPenInputController.MULTI_FINGER_TAP_MAX_DURATION_MS) {
                    when (multiTapMaxPointers) {
                        2 -> onPenActions(listOf(PenAction.UndoRequested))
                        3 -> onPenActions(listOf(PenAction.RedoRequested))
                    }
                }
                resetTouchMode()
            }
            MotionEvent.ACTION_CANCEL -> resetTouchMode()
        }
    }

    private fun captureTwoFingerBaseline(event: MotionEvent) {
        val x0 = event.getX(0); val y0 = event.getY(0)
        val x1 = event.getX(1); val y1 = event.getY(1)
        prevTwoFingerFocusX = (x0 + x1) * 0.5f; prevTwoFingerFocusY = (y0 + y1) * 0.5f
        prevTwoFingerSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(10f)
        prevTwoFingerAngleDeg = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
    }

    private fun resetTouchMode() {
        touchMode = TouchMode.NONE
        multiTapMaxPointers = 0
        multiTapTotalMovementPx = 0f
        activeLabelOp = LabelTransformOp.NONE
        activeLabelSnapshot = null
        latestLabelDuringDrag = null
        activeAiCardOp = AiCardTransformOp.NONE
        activeAiCardSnapshot = null
        latestAiCardDuringDrag = null
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun appendWorldSample(
        screenX: Float, screenY: Float, pressure: Float, tilt: Float, rot: Float, timestampMs: Long,
    ): StrokePoint {
        var (rawWx, rawWy) = if (rulerState.visible && activeRawPoints.isNotEmpty()) {
            val start = activeRawPoints.first()
            val (sx0, sy0) = viewportController.worldToScreen(start.x, start.y)
            val proj = RulerAndProtractor.projectStrokePoint(sx0, sy0, screenX, screenY, rulerState)
            viewportController.screenToWorld(proj.projectedX, proj.projectedY)
        } else {
            viewportController.screenToWorld(screenX, screenY)
        }
        if (documentMode != DocumentMode.NOTEBOOK &&
            (precisionGuides.compassVisible || precisionGuides.orthoLockEnabled ||
                precisionGuides.isometric30LockEnabled || precisionGuides.gridSnapEnabled ||
                precisionGuides.vertexSnapEnabled)
        ) {
            val startPt = activeRawPoints.firstOrNull()
            val snapped = CadSnapEngine.snapWorldPoint(
                wx = rawWx,
                wy = rawWy,
                strokeStartX = startPt?.x,
                strokeStartY = startPt?.y,
                guides = precisionGuides,
            )
            rawWx = snapped.first
            rawWy = snapped.second
        }
        val (wx, wy) = clampIfNotebook(rawWx, rawWy)
        val sp = StrokePoint(wx, wy, pressure, tilt, rot, (timestampMs - activeStrokeStartMs).coerceAtLeast(0L))
        activeRawPoints += sp
        return sp
    }

    private fun updateLiveWetInkOverlay() {
        val snapped = activeSnappedShape
        if (activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO) {
            renderView.activeLassoLoopPoints = activeRawPoints.toList()
            renderView.activeWetPoints = emptyList()
            renderView.invalidate()
            return
        }
        renderView.activeLassoLoopPoints = emptyList()
        if (snapped != null) {
            renderView.clearWetBufferStroke()
            renderView.activeWetPoints = snapped.snappedPoints
            renderView.activeWetAlreadyResampled = false
            renderView.activeWetPredicted = null
        } else if (renderView.wetBufferActive) {
            // O(1) incremental wet buffer active: DO NOT copy full activeWetPoints or redraw 0..lastIndex!
            renderView.activeWetPoints = emptyList()
            renderView.activeWetPredicted = null
        } else {
            val resampledLive = wetResampler.getPointsWithLiveTail()
            renderView.activeWetPoints = if (resampledLive.isNotEmpty()) resampledLive else activeRawPoints.toList()
            renderView.activeWetAlreadyResampled = resampledLive.size >= 2
            renderView.activeWetPredicted = predictedWorldPoint
        }
        renderView.activeWetBrush = activeBrushPreset
        renderView.activeWetBrushParams = activeToolConfig.params
        renderView.activeWetColor = activeSmudgeColorHex
            ?: if (activeBrushPreset.tool == BrushTool.CONSTRUCTION_LINE) "#38BDF8CC" else activeColorHex
        renderView.activeWetShapeType = snapped?.kind?.toShapeType() ?: ShapeType.FREEHAND
        renderView.invalidate()
    }

    private fun cancelActiveStrokeOrErase() {
        isTouchActive = false
        if (isLiveErasing) {
            if (activeEraserPoints.isNotEmpty()) {
                val r = (activeToolConfig.thickness * 0.5f).coerceAtLeast(3f)
                val cancelBox = BoundingBox.fromPoints(activeEraserPoints).expandBy(r + 24f)
                renderView.invalidateTileBounds(cancelBox, layerId = null)
            }
            isLiveErasing = false
            activeEraserPoints.clear()
            lastEraseWorldX = Float.NaN
            lastEraseWorldY = Float.NaN
            onEraseSessionCanceled()
        }
        renderView.activeCursor = ActiveCursorState(visible = false, source = CursorSource.NONE)
        shapeHoldDetector.onUpOrCancel()
        wetResampler.reset()
        renderView.clearWetBufferStroke()
        activeStrokePointerId = null
        activeStrokePageIndex = null
        activeStrokePageBounds = null
        activeSnappedShape = null
        activeSmudgeColorHex = null
        activeRawPoints.clear()
        predictedWorldPoint = null
        renderView.activeWetPoints = emptyList()
        renderView.activeWetAlreadyResampled = false
        renderView.activeWetPredicted = null
        renderView.activeWetPageIndex = null
        renderView.activeWetShapeType = ShapeType.FREEHAND
        renderView.activeLassoLoopPoints = emptyList()
        renderView.invalidate()
    }

    private fun sampleColorAtScreenPoint(sx: Float, sy: Float) {
        if (renderView.width <= 0 || renderView.height <= 0) return
        runCatching {
            val bmp = Bitmap.createBitmap(renderView.width, renderView.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            renderView.draw(c)
            val px = sx.toInt().coerceIn(0, bmp.width - 1)
            val py = sy.toInt().coerceIn(0, bmp.height - 1)
            val argb = bmp.getPixel(px, py)
            bmp.recycle()
            onEyedropperSampled("#%02X%02X%02XFF".format((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF))
        }
    }

    private fun commitActiveVectorStroke() {
        val snapped = activeSnappedShape
        if (snapped == null && activeRawPoints.isEmpty()) {
            cancelActiveStrokeOrErase(); return
        }

        // Area 5: Polygon-based (>40% points inside) Lasso selection!
        if (activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO) {
            val lassoPoly = activeRawPoints.toList()
            val lassoBox = BoundingBox.fromPoints(lassoPoly)
            val candidates = renderView.rTree?.query(lassoBox) ?: emptyList()
            val hitStrokes = candidates
                .filter { entry ->
                    if (entry.payload.isEraserMask) return@filter false
                    if (lassoPoly.size >= 3) {
                        LassoSelectionController.isStrokeInsideLassoPolygon(entry.payload, lassoPoly)
                    } else {
                        entry.bounds.intersects(lassoBox)
                    }
                }
                .map { it.id }
                .toSet()
            val hitLabels = canvasTextLabels
                .filter { lbl ->
                    if (lassoPoly.size >= 3) {
                        LassoSelectionController.isBoxInsideLassoPolygon(lbl.worldBoundingBox(), lassoPoly)
                    } else {
                        lbl.worldBoundingBox().intersects(lassoBox)
                    }
                }
                .map { it.id }
                .toSet()
            val hitAiCards = visibleAiCards()
                .filter { card ->
                    if (lassoPoly.size >= 3) {
                        LassoSelectionController.isBoxInsideLassoPolygon(card.worldBoundingBox(), lassoPoly)
                    } else {
                        card.worldBoundingBox().intersects(lassoBox)
                    }
                }
                .map { it.cardId }
                .toSet()

            cancelActiveStrokeOrErase()
            onLassoSelectionChanged(hitStrokes, hitLabels, hitAiCards)
            return
        }

        if (activeBrushPreset.tool == BrushTool.SMART_TAPE) {
            val box = BoundingBox.fromPoints(activeRawPoints)
            cancelActiveStrokeOrErase()
            if (documentMode == DocumentMode.NOTEBOOK && (box.width >= 10f || box.height >= 10f)) {
                onSmartTapeCreated(box.expandBy(10f))
            }
            return
        }

        val shapeType = snapped?.kind?.toShapeType() ?: ShapeType.FREEHAND
        // Preserved: NEVER run freehand stabilizer/smoother on snapped sharp polygons!
        var finalPoints = snapped?.snappedPoints
            ?: BrushEngine.stabilizeStroke(activeRawPoints, activeBrushPreset.stabilizerStrength)

        // Preserved: Strict Scribble-to-Erase ONLY in NOTEBOOK + ONLY if explicitly enabled + ONLY on writing pens
        val isWritingPen = activeBrushPreset.tool == BrushTool.FOUNTAIN_PEN ||
            activeBrushPreset.tool == BrushTool.BALLPOINT_PEN ||
            activeBrushPreset.tool == BrushTool.TECHNICAL_PEN
        if (snapped == null &&
            scribbleToEraseEnabled &&
            documentMode == DocumentMode.NOTEBOOK &&
            isWritingPen
        ) {
            val maxHWorld = (45f * density) / viewportController.viewport.zoom.coerceAtLeast(0.5f)
            if (ShapeSnapRecognizer.isScribbleToErase(finalPoints, maxDurationMs = 600L, maxHeightWorld = maxHWorld)) {
                val scribbleBox = BoundingBox.fromPoints(finalPoints)
                val eraseStroke = VectorStroke(
                    strokeId = "scribble_${UUID.randomUUID().toString().take(8)}",
                    layerId = activeLayerId,
                    tool = BrushTool.ERASER_STROKE,
                    color = activeColorHex,
                    baseWidth = 14f,
                    createdAt = activeStrokeStartMs,
                    bbox = scribbleBox,
                    points = finalPoints,
                )
                cancelActiveStrokeOrErase()
                bridge.triggerHaptic(HapticCue.TOOL_TOGGLE)
                onStrokeCommitted(eraseStroke)
                return
            }
        }

        if (activeBrushPreset.tool == BrushTool.LIQUIFY_TOOL || activeBrushPreset.tool == BrushTool.FLOOD_FILL || activeBrushPreset.tool == BrushTool.TEXT_TOOL) {
            if (activeBrushPreset.tool == BrushTool.LIQUIFY_TOOL) {
                renderView.clearPathCache()
            }
            cancelActiveStrokeOrErase()
            return
        }

        if (activeBrushPreset.tool == BrushTool.GRADIENT_TOOL && finalPoints.size >= 2) {
            val p0 = finalPoints.first()
            val p1 = finalPoints.last()
            val steps = 18
            val gradPts = (0..steps).map { idx ->
                val t = idx.toFloat() / steps.toFloat()
                StrokePoint(
                    x = p0.x + (p1.x - p0.x) * t,
                    y = p0.y + (p1.y - p0.y) * t,
                    p = (1f - t * 0.75f).coerceIn(0.15f, 1f),
                    tilt = 0f,
                    rot = 0f,
                    dt = idx * 8L,
                )
            }
            val gradStroke = VectorStroke(
                strokeId = "grad_${UUID.randomUUID().toString().take(10)}",
                layerId = activeLayerId,
                tool = BrushTool.AIRBRUSH,
                color = activeColorHex,
                baseWidth = (activeToolConfig.thickness * 3.5f).coerceIn(28f, 120f),
                blendMode = BlendModeType.NORMAL,
                createdAt = activeStrokeStartMs,
                bbox = BoundingBox.fromPoints(gradPts),
                points = gradPts,
                pageIndex = activeStrokePageIndex,
                shapeType = ShapeType.FREEHAND,
                brushParams = activeToolConfig.params.copy(softness = 0.92f, flow = 0.55f, spacing = 0.14f),
            )
            cancelActiveStrokeOrErase()
            onStrokeCommitted(gradStroke)
            return
        }

        if (snapped == null && activeBrushPreset.tool == BrushTool.HIGHLIGHTER &&
            (highlighterAutoStraight || activeToolConfig.params.autoStraighten) && finalPoints.size >= 2
        ) {
            val first = finalPoints.first()
            val last = finalPoints.last()
            finalPoints = listOf(first, last.copy(y = first.y))
        }

        val strokeColor = activeSmudgeColorHex
            ?: if (activeBrushPreset.tool == BrushTool.CONSTRUCTION_LINE) "#38BDF8CC" else activeColorHex

        val pageBounds = if (documentMode == DocumentMode.NOTEBOOK) activeStrokePageBounds else null
        if (pageBounds != null) {
            finalPoints = finalPoints.map { pt ->
                val (cx, cy) = NotebookPageLayout.clampPointToBounds(pt.x, pt.y, pageBounds)
                pt.copy(x = cx, y = cy)
            }
        }

        val stroke = VectorStroke(
            strokeId = "str_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            layerId = activeLayerId,
            tool = activeBrushPreset.tool,
            color = strokeColor,
            baseWidth = activeToolConfig.thickness,
            blendMode = activeToolConfig.blendMode,
            createdAt = activeStrokeStartMs,
            bbox = BoundingBox.fromPoints(finalPoints),
            points = finalPoints,
            pageIndex = activeStrokePageIndex,
            shapeType = shapeType,
            brushParams = activeToolConfig.params,
        )
        cancelActiveStrokeOrErase()
        onStrokeCommitted(stroke)
    }

    private fun isEraserTool(tool: BrushTool): Boolean =
        tool == BrushTool.ERASER_STROKE || tool == BrushTool.ERASER_PARTIAL || tool == BrushTool.KNEADED_ERASER

    private fun syncRenderViewport() {
        val vp = viewportController.viewport
        renderView.viewport = vp
        renderView.rotationDegrees = viewportController.rotationDegrees
        renderView.invalidate()
        onViewportChanged(vp)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val idx = event.actionIndex
        val kind = mapMotionToolType(event.getToolType(idx))
        if (kind == PointerKind.STYLUS || kind == PointerKind.STYLUS_ERASER) {
            // Layer 2: Record stylus hover activity for 500ms Stylus Proximity Lockout!
            inputFilter.recordStylusActivity(event.eventTime)
        }
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            if (!isTouchActive && renderView.activeCursor.source == CursorSource.HOVER) {
                renderView.activeCursor = ActiveCursorState(visible = false, source = CursorSource.NONE)
                renderView.invalidate()
            }
            val actions = bridge.onHoverEvent(event)
            if (actions.isNotEmpty()) onPenActions(actions)
            return true
        }
        val actions = bridge.onHoverEvent(event)
        // Strict single-cursor guard: NEVER display hover cursor while touch/eraser is actively pressed!
        if (!isTouchActive) {
            for (action in actions) {
                if (action is PenAction.HoverUpdated) {
                    val radiusPx = (activeToolConfig.thickness * viewportController.viewport.zoom * 0.5f).coerceAtLeast(3f)
                    renderView.activeCursor = ActiveCursorState(
                        screenX = action.cursor.x,
                        screenY = action.cursor.y,
                        radiusPx = radiusPx,
                        visible = action.cursor.visible,
                        isEraser = isEraserTool(activeBrushPreset.tool),
                        orientationRadians = action.cursor.orientationRadians,
                        source = if (action.cursor.visible) CursorSource.HOVER else CursorSource.NONE,
                    )
                    renderView.invalidate()
                }
            }
        }
        if (actions.isNotEmpty()) onPenActions(actions)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && vScroll != 0f) {
                viewportController.zoomAround(if (vScroll > 0) 1.12f else 0.89f, event.x, event.y)
                syncRenderViewport()
                return true
            }
        }
        val actions = bridge.onGenericMotionEvent(event)
        if (actions.isNotEmpty()) { onPenActions(actions); return true }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val actions = bridge.onKeyDown(keyCode, event)
        if (actions.isNotEmpty()) { onPenActions(actions); return true }
        return super.onKeyDown(keyCode, event)
    }
}

/**
 * Zero-Allocation Hardware-Accelerated Tiled Renderer:
 * - Single-draw-call GPU AGSL RuntimeShader endless grid
 * - 512x512 TiledCanvasCache (Dry Ink) + Live Wet Ink split -> O(1) steady-state frame time < 8ms!
 * - Interactive Lasso Bounding Box + 4 corner + 4 edge + top rotate handle + 120Hz Matrix transform preview
 * - Adaptive outline Eraser Cursor Ring under stylus tip
 * - Strict Notebook per-page clipRect + MathResultObject & AI Note Card handles preserved
 */
private class UnifiedCanvasRenderView(
    context: Context,
    private val density: Float,
    private val onPerfMetrics: (CanvasPerfMetrics) -> Unit,
) : View(context) {
    private val gpuGridShader = EndlessGridShaderRenderer()
    private val proRenderer = ProStrokeRenderer()
    private val tiledCache = TiledCanvasCache(proRenderer)

    // Pre-allocated scratch geometry & Paints (ZERO allocations inside onDraw!)
    private val reusableRect = RectF()
    private val contentRect = RectF()
    private val frenchCurvePath = Path()
    private val lassoLoopPath = Path()
    private val lassoMatrix = Matrix()
    private val guideOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x9938BDF8.toInt()
        strokeWidth = 1.6f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val symmetryGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xAA8B5CF6.toInt()
        strokeWidth = 1.8f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pageFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pageMarginPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelSelBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF8B5CF6.toInt()
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFF8FAFC.toInt()
    }
    private val tapeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tapeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xAA8B5CF6.toInt()
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val aiCardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB181A24.toInt() }
    private val aiCardHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x338B5CF6 }
    private val aiCardStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF8B5CF6.toInt()
        strokeWidth = 2f
    }
    private val aiCardSelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFA78BFA.toInt()
        strokeWidth = 2.6f
    }
    private val aiTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF8FAFC.toInt()
        isFakeBoldText = true
    }
    private val aiBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCBD5E1.toInt()
    }
    private val lassoBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF8B5CF6.toInt()
        pathEffect = DashPathEffect(floatArrayOf(10f, 7f), 0f)
    }
    private val lassoHandleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF8B5CF6.toInt()
    }
    private val lassoAngleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val eraserOutlineDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x88000000.toInt()
    }
    private val eraserOutlineLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xE6F8FAFC.toInt()
    }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = 0xFF8B5CF6.toInt()
    }
    private val rulerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC8B5CF6.toInt()
        strokeWidth = 3f
    }

    // Pre-allocated handle coordinates buffers (zero arrayOf allocations in onDraw)
    private val aiHandleXs = FloatArray(6)
    private val aiHandleYs = FloatArray(6)
    private val lassoCornerXs = FloatArray(4)
    private val lassoCornerYs = FloatArray(4)
    private val lassoEdgeXs = FloatArray(4)
    private val lassoEdgeYs = FloatArray(4)

    var viewport: CameraViewport = CameraViewport()
    var rotationDegrees: Float = 0f
    var documentMode: DocumentMode = DocumentMode.SKETCH
    var notebookPages: List<NotebookPage> = emptyList()
    var layers: List<CanvasLayer> = emptyList()
        private set
    private var sortedLayers: List<CanvasLayer> = emptyList()
    var rTree: SpatialRTree<VectorStroke>? = null
    var gridConfig: GridConfig = GridConfig()
    var rulerState: RulerState = RulerState()
    var symmetryConfig: SymmetryConfig = SymmetryConfig()
    var precisionGuides: PrecisionGuidesState = PrecisionGuidesState()
    var activeCursor: ActiveCursorState = ActiveCursorState()
    var isDarkMode: Boolean = true
    var trackPerfHud: Boolean = false

    // Persistent O(1) Offscreen Wet Stroke Buffer (re-allocated ONLY in onSizeChanged!)
    private var activeStrokeBitmap: Bitmap? = null
    private var activeStrokeCanvas: Canvas? = null
    private val wetCompositePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val wetMultiplyXfer = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val wetScreenXfer = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private var lastDrawnDabIndex: Int = 0
    var wetBufferActive: Boolean = false
        private set
    private var wetBufTool: BrushTool = BrushTool.TECHNICAL_PEN
    private var wetBufColorHex: String = "#F8FAFCFF"
    private var wetBufBaseWidth: Float = 4f
    private var wetBufParams: StrokeBrushParams = ProBrushEngine.defaultToolConfig(BrushTool.TECHNICAL_PEN).params
    private var wetBufNotebookClipBounds: BoundingBox? = null

    // Wet ink fallback state (used ONLY for 1-path Shape Snap live preview)
    var activeWetPoints: List<StrokePoint> = emptyList()
    var activeWetAlreadyResampled: Boolean = false
    var activeWetPredicted: Pair<Float, Float>? = null
    var activeWetPageIndex: Int? = null
    var activeWetBrush: BrushPreset = BrushEngine.defaultPreset(BrushTool.TECHNICAL_PEN)
    var activeWetBrushParams: StrokeBrushParams = ProBrushEngine.defaultToolConfig(BrushTool.TECHNICAL_PEN).params
    var activeWetColor: String = "#F8FAFCFF"
    var activeWetShapeType: ShapeType = ShapeType.FREEHAND

    // Lasso live preview & selection box state
    var activeLassoLoopPoints: List<StrokePoint> = emptyList()
    var lassoSelectionBounds: BoundingBox? = null
    var lassoLiveTransform: LassoTransform = LassoTransform.IDENTITY
    var lassoIsRotating: Boolean = false
    var lassoExcludedStrokeIds: Set<String> = emptySet()
    var lassoPreviewStrokes: List<VectorStroke> = emptyList()
    var lassoPreviewHasMasks: Boolean = false

    var selectedStrokeIds: Set<String> = emptySet()
    var selectedMathLabelId: String? = null
    var selectedMathLabelIds: Set<String> = emptySet()
    var selectedAiCardId: String? = null
    var selectedAiCardIds: Set<String> = emptySet()
    var smartTapes: List<SmartTapeBlock> = emptyList()
    var canvasTextLabels: List<CanvasTextLabelEntity> = emptyList()
    var pinnedAiCards: List<PinnedAiNoteCard> = emptyList()
    private var pdfFirstPageBitmap: Bitmap? = null

    private var lastFrameStartNanos: Long = 0L
    private var lastPerfEmitMs: Long = 0L

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (activeStrokeBitmap == null || activeStrokeBitmap!!.width != w || activeStrokeBitmap!!.height != h)) {
            activeStrokeBitmap?.recycle()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            activeStrokeBitmap = bmp
            activeStrokeCanvas = Canvas(bmp)
        }
    }

    fun beginWetBufferStroke(
        tool: BrushTool,
        colorHex: String,
        baseWidth: Float,
        params: StrokeBrushParams,
        notebookClipBounds: BoundingBox?,
    ) {
        if (activeStrokeBitmap == null && width > 0 && height > 0) {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            activeStrokeBitmap = bmp
            activeStrokeCanvas = Canvas(bmp)
        }
        activeStrokeCanvas?.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        lastDrawnDabIndex = 0
        wetBufTool = tool
        wetBufColorHex = colorHex
        wetBufBaseWidth = baseWidth
        wetBufParams = params
        wetBufNotebookClipBounds = notebookClipBounds
        val style = proRenderer.computeWetCompositeStyle(tool, params, isDarkMode)
        wetCompositePaint.alpha = style.alphaInt
        wetCompositePaint.xfermode = when {
            style.useMultiply -> wetMultiplyXfer
            style.useScreen -> wetScreenXfer
            else -> null
        }
        wetBufferActive = activeStrokeBitmap != null && activeStrokeCanvas != null
    }

    fun appendWetBufferSlice(emittedPoints: List<StrokePoint>) {
        val c = activeStrokeCanvas ?: return
        if (!wetBufferActive || emittedPoints.isEmpty()) return
        if (lastDrawnDabIndex >= emittedPoints.size) return
        val safeZoom = if (viewport.zoom.isFinite()) viewport.zoom.coerceIn(0.08f, 12.0f) else 1.0f
        c.save()
        c.translate(viewport.offsetX, viewport.offsetY)
        if (rotationDegrees != 0f) c.rotate(rotationDegrees)
        c.scale(safeZoom, safeZoom)
        wetBufNotebookClipBounds?.let { b -> c.clipRect(b.minX, b.minY, b.maxX, b.maxY) }
        proRenderer.renderIncrementalWetSlice(
            canvas = c,
            points = emittedPoints,
            fromIndex = lastDrawnDabIndex,
            tool = wetBufTool,
            colorHex = wetBufColorHex,
            baseWidth = wetBufBaseWidth,
            rawParams = wetBufParams,
            safeZoom = safeZoom,
            isDarkCanvas = isDarkMode,
        )
        c.restore()
        lastDrawnDabIndex = emittedPoints.size
    }

    fun clearWetBufferStroke() {
        if (wetBufferActive || lastDrawnDabIndex > 0) {
            activeStrokeCanvas?.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
        lastDrawnDabIndex = 0
        wetBufferActive = false
        wetBufNotebookClipBounds = null
    }

    fun invalidateStrokesGeometry(strokeIds: Set<String>) {
        for (id in strokeIds) {
            proRenderer.invalidateStroke(id)
        }
    }

    fun eraseLiveTileSegment(
        layerId: String?,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radiusWorld: Float,
        softness: Float,
    ) {
        tiledCache.eraseRasterSegment(layerId, x0, y0, x1, y1, radiusWorld, softness)
    }

    fun updateLayers(nextLayers: List<CanvasLayer>) {
        layers = nextLayers
        sortedLayers = nextLayers.sortedBy { it.order }
    }

    fun clearPathCache() {
        proRenderer.clearCache()
    }

    fun invalidateTileCacheAll() {
        tiledCache.invalidateAll()
        proRenderer.clearCache()
    }

    fun invalidateTileBounds(bounds: BoundingBox, layerId: String?) {
        tiledCache.invalidateBounds(bounds, layerId)
    }

    fun commitStrokesIncremental(strokes: List<VectorStroke>) {
        for (i in strokes.indices) {
            tiledCache.commitStrokeIncremental(
                stroke = strokes[i],
                isDarkCanvas = isDarkMode,
                measurementUnit = precisionGuides.measurementUnit,
                scaleFactor = precisionGuides.scaleFactor,
            )
        }
    }

    fun eraseRasterTileCircle(
        layerId: String,
        worldX: Float,
        worldY: Float,
        radiusWorld: Float,
        softness: Float,
    ) {
        tiledCache.eraseRasterCircle(layerId, worldX, worldY, radiusWorld, softness)
    }

    fun loadPdfFirstPage(filePath: String?) {
        pdfFirstPageBitmap?.recycle()
        pdfFirstPageBitmap = null
        if (filePath.isNullOrBlank() || !filePath.endsWith(".pdf", ignoreCase = true)) return
        val file = File(filePath)
        if (!file.exists()) return
        runCatching {
            AndroidPdfiumRenderer(file).use { renderer ->
                if (renderer.pageCount > 0) pdfFirstPageBitmap = renderer.renderPage(0, scale = 1.75f)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val frameStart = System.nanoTime()
        var drawCalls = 0
        super.onDraw(canvas)

        val safeZoom = if (viewport.zoom.isFinite()) viewport.zoom.coerceIn(0.08f, 12.0f) else 1.0f
        canvas.drawColor(if (isDarkMode) 0xFF0D0E12.toInt() else 0xFFE2E8F0.toInt())
        drawCalls++

        // Endless Canvas GPU AGSL RuntimeShader rendered in 1 draw call BEFORE camera matrix
        var gpuGridDrawn = false
        if (documentMode != DocumentMode.NOTEBOOK && rotationDegrees == 0f) {
            gpuGridDrawn = gpuGridShader.drawGpuGrid(
                canvas, width.toFloat(), height.toFloat(), viewport, gridConfig, isDarkMode,
            )
            if (gpuGridDrawn) drawCalls++
        }

        val visibleWorld = viewport.visibleWorldBounds(width.toFloat(), height.toFloat()).expandBy(120f / safeZoom)

        canvas.save()
        canvas.translate(viewport.offsetX, viewport.offsetY)
        if (rotationDegrees != 0f) canvas.rotate(rotationDegrees)
        canvas.scale(safeZoom, safeZoom)

        val tree = rTree
        var aiLayerVisible = true
        for (i in sortedLayers.indices) {
            if (sortedLayers[i].kind == LayerKind.AI_NOTES) {
                aiLayerVisible = sortedLayers[i].visible
                break
            }
        }

        if (documentMode == DocumentMode.NOTEBOOK) {
            // Strict per-page rendering & clipRect in NOTEBOOK mode using O(1) TiledCanvasCache!
            val pageEntries = NotebookPageLayout.allPageBounds(notebookPages)
            pageFillPaint.color = if (isDarkMode) 0xFF161822.toInt() else 0xFFFFFFFF.toInt()
            pageMarginPaint.color = if (isDarkMode) 0xFF1D2030.toInt() else 0xFFF1F5F9.toInt()
            pageBorderPaint.color = if (isDarkMode) 0x338B5CF6 else 0x33334155
            pageBorderPaint.strokeWidth = 1.5f / safeZoom.coerceAtLeast(0.25f)

            for (pIdx in pageEntries.indices) {
                val (page, bounds) = pageEntries[pIdx]
                if (!bounds.intersects(visibleWorld)) continue
                val leftExpand = page.widthPt * page.marginLeftRatio
                val rightExpand = page.widthPt * page.marginRightRatio
                reusableRect.set(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)

                canvas.drawRoundRect(reusableRect, 8f, 8f, pageFillPaint); drawCalls++
                if (page.pageIndex == 0 && pdfFirstPageBitmap != null) {
                    contentRect.set(bounds.minX + leftExpand, bounds.minY, bounds.maxX - rightExpand, bounds.maxY)
                    canvas.drawBitmap(pdfFirstPageBitmap!!, null, contentRect, null); drawCalls++
                }
                if (leftExpand > 0f) {
                    canvas.drawRect(bounds.minX, bounds.minY, bounds.minX + leftExpand, bounds.maxY, pageMarginPaint); drawCalls++
                }
                if (rightExpand > 0f) {
                    canvas.drawRect(bounds.maxX - rightExpand, bounds.minY, bounds.maxX, bounds.maxY, pageMarginPaint); drawCalls++
                }
                drawCalls += drawPageTemplate(canvas, reusableRect, page.template, safeZoom)

                canvas.save()
                canvas.clipRect(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)

                // Dry Ink: O(1) tiled bitmap blit per visible layer
                if (tree != null) {
                    for (i in sortedLayers.indices) {
                        val layer = sortedLayers[i]
                        if (!layer.visible || layer.kind == LayerKind.AI_NOTES) continue
                        drawCalls += tiledCache.drawLayerVisibleTiles(
                            canvas = canvas,
                            layer = layer,
                            visibleWorld = visibleWorld,
                            safeZoom = safeZoom,
                            rTree = tree,
                            excludedStrokeIds = lassoExcludedStrokeIds,
                            isDarkCanvas = isDarkMode,
                            measurementUnit = precisionGuides.measurementUnit,
                            scaleFactor = precisionGuides.scaleFactor,
                            pageIndexFilter = page.pageIndex,
                            pageClipBounds = bounds,
                        )
                    }
                }

                // Live Lasso Matrix-transformed preview strokes on this page
                if (lassoPreviewStrokes.isNotEmpty()) {
                    drawCalls += drawLassoLivePreviewStrokes(canvas, safeZoom)
                }

                if (canvasTextLabels.isNotEmpty()) {
                    drawCalls += drawMathTextLabels(canvas, canvasTextLabels, safeZoom, page.pageIndex, bounds)
                }

                if (activeWetPoints.isNotEmpty() &&
                    (activeWetPageIndex == page.pageIndex || activeWetPageIndex == null)
                ) {
                    drawCalls += drawLiveWetInk(canvas, safeZoom)
                }

                if (smartTapes.isNotEmpty()) {
                    tapeBorderPaint.strokeWidth = 2f / safeZoom.coerceAtLeast(0.3f)
                    for (i in smartTapes.indices) {
                        val tape = smartTapes[i]
                        if (tape.pageIndex != page.pageIndex) continue
                        reusableRect.set(tape.bbox.minX, tape.bbox.minY, tape.bbox.maxX, tape.bbox.maxY)
                        tapeFillPaint.color = if (tape.revealed) 0x1F8B5CF6 else 0xEB8B5CF6.toInt()
                        canvas.drawRoundRect(reusableRect, 8f, 8f, tapeFillPaint); drawCalls++
                        if (tape.revealed) {
                            canvas.drawRoundRect(reusableRect, 8f, 8f, tapeBorderPaint); drawCalls++
                        }
                    }
                }

                if (aiLayerVisible && pinnedAiCards.isNotEmpty()) {
                    drawCalls += drawPinnedAiCards(canvas, pinnedAiCards, safeZoom, page.pageIndex, bounds)
                }

                canvas.restore()

                reusableRect.set(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)
                canvas.drawRoundRect(reusableRect, 8f, 8f, pageBorderPaint); drawCalls++
            }
        } else {
            if (!gpuGridDrawn) {
                drawCalls += drawFallbackEndlessGrid(canvas, visibleWorld, safeZoom)
            }

            // Dry Ink: O(1) tiled bitmap blit (~6-12 drawBitmap calls total regardless of stroke count!)
            if (tree != null) {
                for (i in sortedLayers.indices) {
                    val layer = sortedLayers[i]
                    if (!layer.visible || layer.kind == LayerKind.AI_NOTES) continue
                    drawCalls += tiledCache.drawLayerVisibleTiles(
                        canvas = canvas,
                        layer = layer,
                        visibleWorld = visibleWorld,
                        safeZoom = safeZoom,
                        rTree = tree,
                        excludedStrokeIds = lassoExcludedStrokeIds,
                        isDarkCanvas = isDarkMode,
                        measurementUnit = precisionGuides.measurementUnit,
                        scaleFactor = precisionGuides.scaleFactor,
                    )
                }
            }

            // Live Lasso Matrix-transformed preview strokes
            if (lassoPreviewStrokes.isNotEmpty()) {
                drawCalls += drawLassoLivePreviewStrokes(canvas, safeZoom)
            }

            if (canvasTextLabels.isNotEmpty()) {
                drawCalls += drawMathTextLabels(canvas, canvasTextLabels, safeZoom, null, null)
            }

            // Wet Ink: ONLY the single currently active stroke renders live on top!
            if (activeWetPoints.isNotEmpty()) {
                drawCalls += drawLiveWetInk(canvas, safeZoom)
            }

            if (aiLayerVisible && pinnedAiCards.isNotEmpty()) {
                drawCalls += drawPinnedAiCards(canvas, pinnedAiCards, safeZoom, null, null)
            }

            drawCalls += drawProStudioGuidesWorld(canvas, visibleWorld, safeZoom)
        }

        // Area 5: Live Lasso drawing loop OR interactive 8-handle + rotate selection box
        if (activeLassoLoopPoints.size >= 2) {
            drawCalls += drawActiveLassoLoop(canvas, safeZoom)
        } else if (lassoSelectionBounds != null) {
            drawCalls += drawInteractiveLassoBox(canvas, lassoSelectionBounds!!, safeZoom)
        }

        canvas.restore()

        // O(1) Single-Call Persistent Wet Stroke Buffer Blit (ZERO per-frame dab loop, ZERO saveLayer!)
        val wetBmp = activeStrokeBitmap
        if (wetBufferActive && wetBmp != null && lastDrawnDabIndex > 0) {
            canvas.drawBitmap(wetBmp, 0f, 0f, wetCompositePaint)
            drawCalls++
        }

        if (rulerState.visible) {
            drawRulerOverlay(canvas); drawCalls++
        }

        // Single Unified Cursor (Active Touch Eraser OR Hover — NEVER two rings simultaneously!)
        val cur = activeCursor
        if (cur.visible && cur.source != CursorSource.NONE) {
            canvas.save()
            canvas.translate(cur.screenX, cur.screenY)
            val r = cur.radiusPx.coerceAtLeast(3f)
            if (cur.isEraser) {
                eraserOutlineDarkPaint.strokeWidth = 2.6f
                eraserOutlineLightPaint.strokeWidth = 1.6f
                eraserOutlineLightPaint.color = if (isDarkMode) 0xE6F8FAFC.toInt() else 0xE6334155.toInt()
                canvas.drawCircle(0f, 0f, r, eraserOutlineDarkPaint)
                canvas.drawCircle(0f, 0f, r, eraserOutlineLightPaint)
            } else {
                canvas.rotate(Math.toDegrees(cur.orientationRadians.toDouble()).toFloat())
                canvas.drawOval(-r, -r * 0.65f, r, r * 0.65f, hoverPaint)
                canvas.drawLine(-r - 4f, 0f, r + 4f, 0f, hoverPaint)
            }
            canvas.restore()
            drawCalls += 2
        }

        if (trackPerfHud) {
            val elapsedMs = (System.nanoTime() - frameStart) / 1_000_000f
            val nowMs = System.currentTimeMillis()
            val frameDeltaNs = if (lastFrameStartNanos > 0L) (frameStart - lastFrameStartNanos).coerceAtLeast(1L) else 8_333_333L
            lastFrameStartNanos = frameStart
            if (nowMs - lastPerfEmitMs >= 180L) {
                lastPerfEmitMs = nowMs
                val fps = (1_000_000_000L / frameDeltaNs).toInt().coerceIn(1, 120)
                onPerfMetrics(CanvasPerfMetrics(fps = fps, frameMs = elapsedMs, drawCalls = drawCalls))
            }
        }
    }

    private fun applyLassoTransformToMatrix(t: LassoTransform) {
        lassoMatrix.reset()
        lassoMatrix.postTranslate(-t.pivotX, -t.pivotY)
        lassoMatrix.postScale(t.scaleX, t.scaleY)
        lassoMatrix.postRotate(t.rotationDeg)
        lassoMatrix.postTranslate(t.pivotX + t.translateX, t.pivotY + t.translateY)
    }

    private fun drawLassoLivePreviewStrokes(canvas: Canvas, safeZoom: Float): Int {
        var calls = 0
        applyLassoTransformToMatrix(lassoLiveTransform)
        // If selected strokes carry EraserMasks, isolate in a saveLayer so CLEAR punches ONLY the preview!
        val layerSave = if (lassoPreviewHasMasks) {
            canvas.saveLayer(null, null)
        } else {
            canvas.save()
        }
        canvas.concat(lassoMatrix)
        for (i in lassoPreviewStrokes.indices) {
            val s = lassoPreviewStrokes[i]
            calls += if (s.isEraserMask) {
                proRenderer.renderEraserMaskStroke(
                    canvas = canvas,
                    strokeId = s.strokeId,
                    points = s.points,
                    baseWidth = s.baseWidth,
                    softness = s.eraserSoftness,
                )
            } else {
                proRenderer.renderStroke(
                    canvas = canvas,
                    strokeId = s.strokeId,
                    points = s.points,
                    predicted = null,
                    tool = s.tool,
                    colorHex = s.color,
                    baseWidth = s.baseWidth,
                    rawParams = s.brushParams,
                    shapeType = s.shapeType,
                    safeZoom = safeZoom,
                    layerBlendMode = BlendModeType.NORMAL,
                    measurementUnit = precisionGuides.measurementUnit,
                    scaleFactor = precisionGuides.scaleFactor,
                    isDarkCanvas = isDarkMode,
                )
            }
        }
        canvas.restoreToCount(layerSave)
        return calls
    }

    private fun drawActiveLassoLoop(canvas: Canvas, safeZoom: Float): Int {
        lassoLoopPath.reset()
        lassoLoopPath.moveTo(activeLassoLoopPoints[0].x, activeLassoLoopPoints[0].y)
        for (i in 1 until activeLassoLoopPoints.size) {
            lassoLoopPath.lineTo(activeLassoLoopPoints[i].x, activeLassoLoopPoints[i].y)
        }
        lassoBoxPaint.strokeWidth = 2.2f / safeZoom.coerceAtLeast(0.2f)
        canvas.drawPath(lassoLoopPath, lassoBoxPaint)
        return 1
    }

    private fun drawInteractiveLassoBox(canvas: Canvas, bounds: BoundingBox, safeZoom: Float): Int {
        val invZ = 1f / safeZoom.coerceAtLeast(0.18f)
        val t = lassoLiveTransform
        val hasLiveTransform = !t.isIdentity

        canvas.save()
        if (hasLiveTransform) {
            applyLassoTransformToMatrix(t)
            canvas.concat(lassoMatrix)
        }

        val strokeW = 2.0f * invZ
        lassoBoxPaint.strokeWidth = strokeW
        lassoHandleStrokePaint.strokeWidth = 2.2f * invZ

        reusableRect.set(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)
        canvas.drawRect(reusableRect, lassoBoxPaint)

        val cornerR = (7.5f * density) * invZ
        val edgeHalf = (5.5f * density) * invZ
        val rotStem = (34f * density) * invZ

        // 4 Corner handles (proportional resize)
        lassoCornerXs[0] = bounds.minX; lassoCornerYs[0] = bounds.minY
        lassoCornerXs[1] = bounds.maxX; lassoCornerYs[1] = bounds.minY
        lassoCornerXs[2] = bounds.maxX; lassoCornerYs[2] = bounds.maxY
        lassoCornerXs[3] = bounds.minX; lassoCornerYs[3] = bounds.maxY
        for (i in 0 until 4) {
            canvas.drawCircle(lassoCornerXs[i], lassoCornerYs[i], cornerR, handleFillPaint)
            canvas.drawCircle(lassoCornerXs[i], lassoCornerYs[i], cornerR, lassoHandleStrokePaint)
        }

        // 4 Edge handles (single-axis X / Y resize)
        lassoEdgeXs[0] = bounds.centerX; lassoEdgeYs[0] = bounds.minY
        lassoEdgeXs[1] = bounds.maxX; lassoEdgeYs[1] = bounds.centerY
        lassoEdgeXs[2] = bounds.centerX; lassoEdgeYs[2] = bounds.maxY
        lassoEdgeXs[3] = bounds.minX; lassoEdgeYs[3] = bounds.centerY
        for (i in 0 until 4) {
            reusableRect.set(
                lassoEdgeXs[i] - edgeHalf,
                lassoEdgeYs[i] - edgeHalf,
                lassoEdgeXs[i] + edgeHalf,
                lassoEdgeYs[i] + edgeHalf,
            )
            canvas.drawRoundRect(reusableRect, edgeHalf * 0.45f, edgeHalf * 0.45f, handleFillPaint)
            canvas.drawRoundRect(reusableRect, edgeHalf * 0.45f, edgeHalf * 0.45f, lassoHandleStrokePaint)
        }

        // Top Rotation handle + stem
        val rotX = bounds.centerX
        val rotY = bounds.minY - rotStem
        canvas.drawLine(bounds.centerX, bounds.minY, rotX, rotY, lassoHandleStrokePaint)
        canvas.drawCircle(rotX, rotY, cornerR * 1.1f, handleFillPaint)
        canvas.drawCircle(rotX, rotY, cornerR * 1.1f, lassoHandleStrokePaint)

        if (lassoIsRotating && abs(t.rotationDeg) >= 0.5f) {
            lassoAngleTextPaint.textSize = (12f * density) * invZ
            canvas.drawText("${t.rotationDeg.roundToInt()}°", rotX, rotY - cornerR * 1.8f, lassoAngleTextPaint)
        }

        canvas.restore()
        return 20
    }

    private fun drawMathTextLabels(
        canvas: Canvas,
        labels: List<CanvasTextLabelEntity>,
        safeZoom: Float,
        pageIndexFilter: Int?,
        pageBounds: BoundingBox?,
    ): Int {
        var calls = 0
        val invZ = 1f / safeZoom.coerceAtLeast(0.2f)
        val hasLassoMove = !lassoLiveTransform.isIdentity && selectedMathLabelIds.isNotEmpty()
        for (i in labels.indices) {
            val lbl = labels[i]
            val box = lbl.worldBoundingBox()
            if (pageIndexFilter != null && lbl.pageIndex != pageIndexFilter && (pageBounds == null || !box.intersects(pageBounds))) {
                continue
            }
            canvas.save()
            if (hasLassoMove && lbl.id in selectedMathLabelIds) {
                applyLassoTransformToMatrix(lassoLiveTransform)
                canvas.concat(lassoMatrix)
            }
            if (lbl.rotationDeg != 0f) {
                canvas.rotate(lbl.rotationDeg, box.centerX, box.centerY)
            }
            labelTextPaint.color = ColorMath.hexToArgbInt(lbl.colorHex)
            labelTextPaint.textSize = (lbl.fontSizeSp * lbl.scale).coerceIn(10f, 180f)
            canvas.drawText(lbl.text, lbl.worldX, lbl.worldY, labelTextPaint)
            calls++

            if (lbl.id == selectedMathLabelId && selectedStrokeIds.isEmpty()) {
                reusableRect.set(box.minX, box.minY, box.maxX, box.maxY)
                labelSelBoxPaint.strokeWidth = 2f * invZ
                canvas.drawRect(reusableRect, labelSelBoxPaint)

                val hr = 7f * invZ
                canvas.drawCircle(box.minX, box.minY, hr, handleFillPaint)
                canvas.drawCircle(box.minX, box.minY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.maxX, box.minY, hr, handleFillPaint)
                canvas.drawCircle(box.maxX, box.minY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.maxX, box.maxY, hr, handleFillPaint)
                canvas.drawCircle(box.maxX, box.maxY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.minX, box.maxY, hr, handleFillPaint)
                canvas.drawCircle(box.minX, box.maxY, hr, labelSelBoxPaint)

                val rotY = box.minY - 30f * invZ
                canvas.drawLine(box.centerX, box.minY, box.centerX, rotY, labelSelBoxPaint)
                canvas.drawCircle(box.centerX, rotY, hr, handleFillPaint)
                canvas.drawCircle(box.centerX, rotY, hr, labelSelBoxPaint)
                calls += 11
            }
            canvas.restore()
        }
        return calls
    }

    private fun drawPinnedAiCards(
        canvas: Canvas,
        cards: List<PinnedAiNoteCard>,
        safeZoom: Float,
        pageIndexFilter: Int?,
        pageBounds: BoundingBox?,
    ): Int {
        var calls = 0
        val invZ = 1f / safeZoom.coerceAtLeast(0.2f)
        aiCardStrokePaint.strokeWidth = 1.6f * invZ
        aiCardSelStrokePaint.strokeWidth = 2.4f * invZ
        aiCardBgPaint.color = if (isDarkMode) 0xEB181A24.toInt() else 0xF5FFFFFF.toInt()
        aiTitlePaint.color = if (isDarkMode) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt()
        aiBodyPaint.color = if (isDarkMode) 0xFFCBD5E1.toInt() else 0xFF334155.toInt()
        val hasLassoMove = !lassoLiveTransform.isIdentity && selectedAiCardIds.isNotEmpty()

        for (i in cards.indices) {
            val card = cards[i]
            val box = card.worldBoundingBox()
            if (pageIndexFilter != null && card.pageIndex != pageIndexFilter && (pageBounds == null || !box.intersects(pageBounds))) {
                continue
            }
            val isSelected = card.cardId == selectedAiCardId || card.cardId in selectedAiCardIds

            canvas.save()
            if (hasLassoMove && card.cardId in selectedAiCardIds) {
                applyLassoTransformToMatrix(lassoLiveTransform)
                canvas.concat(lassoMatrix)
            }

            canvas.drawLine(card.anchorX, card.anchorY, box.minX, box.minY + 18f, aiCardStrokePaint)
            calls++

            reusableRect.set(box.minX, box.minY, box.maxX, box.maxY)
            canvas.drawRoundRect(reusableRect, 12f, 12f, aiCardBgPaint)
            canvas.drawRoundRect(reusableRect, 12f, 12f, if (isSelected) aiCardSelStrokePaint else aiCardStrokePaint)
            calls += 2

            if (card.isCollapsed) {
                aiTitlePaint.textSize = 13f
                canvas.save()
                canvas.clipRect(box.minX + 6f, box.minY + 4f, box.maxX - 6f, box.maxY - 4f)
                canvas.drawText("✨ ${card.title}", box.minX + 12f, box.centerY + 4.5f, aiTitlePaint)
                canvas.restore()
                calls++
            } else {
                val headerH = 32f * card.scale
                canvas.save()
                canvas.clipRect(box.minX + 2f, box.minY + 2f, box.maxX - 2f, box.maxY - 2f)

                reusableRect.set(box.minX, box.minY, box.maxX, box.minY + headerH)
                canvas.drawRect(reusableRect, aiCardHeaderPaint)
                aiTitlePaint.textSize = (13.5f * card.scale).coerceIn(10f, 28f)
                canvas.drawText("✨ ${card.title}", box.minX + 12f, box.minY + headerH * 0.68f, aiTitlePaint)
                calls += 2

                val bodyFontSize = (11.5f * card.scale).coerceIn(9f, 24f)
                aiBodyPaint.textSize = bodyFontSize
                val lineHeight = bodyFontSize * 1.38f
                val maxTextWidth = (box.width - 24f).coerceAtLeast(40f)
                var textY = box.minY + headerH + lineHeight + 2f
                val maxTextY = box.maxY - 8f

                val body = card.markdownBody
                var paraStart = 0
                val bodyLen = body.length
                while (paraStart <= bodyLen && textY <= maxTextY) {
                    val nlIdx = body.indexOf('\n', paraStart)
                    val paraEnd = if (nlIdx >= 0) nlIdx else bodyLen
                    var start = paraStart
                    if (paraEnd == paraStart) {
                        textY += lineHeight * 0.6f
                    } else {
                        while (start < paraEnd && textY <= maxTextY) {
                            var count = aiBodyPaint.breakText(body, start, paraEnd, true, maxTextWidth, null)
                            if (count <= 0) break
                            if (start + count < paraEnd) {
                                val lastSpace = body.lastIndexOf(' ', start + count - 1)
                                if (lastSpace > start + count / 3) {
                                    count = lastSpace - start + 1
                                }
                            }
                            canvas.drawText(body, start, start + count, box.minX + 12f, textY, aiBodyPaint)
                            calls++
                            start += count
                            while (start < paraEnd && body[start] == ' ') start++
                            textY += lineHeight
                        }
                    }
                    if (nlIdx < 0) break
                    paraStart = nlIdx + 1
                }
                canvas.restore()
            }

            if (card.cardId == selectedAiCardId && !card.isCollapsed && selectedStrokeIds.isEmpty()) {
                val hr = 6.5f * invZ
                labelSelBoxPaint.strokeWidth = 2f * invZ
                aiHandleXs[0] = box.minX; aiHandleYs[0] = box.minY
                aiHandleXs[1] = box.maxX; aiHandleYs[1] = box.minY
                aiHandleXs[2] = box.maxX; aiHandleYs[2] = box.maxY
                aiHandleXs[3] = box.minX; aiHandleYs[3] = box.maxY
                aiHandleXs[4] = box.maxX; aiHandleYs[4] = box.centerY
                aiHandleXs[5] = box.centerX; aiHandleYs[5] = box.maxY
                for (h in 0 until 6) {
                    canvas.drawCircle(aiHandleXs[h], aiHandleYs[h], hr, handleFillPaint)
                    canvas.drawCircle(aiHandleXs[h], aiHandleYs[h], hr, labelSelBoxPaint)
                    calls += 2
                }
            }
            canvas.restore()
        }
        return calls
    }

    private fun drawLiveWetInk(canvas: Canvas, safeZoom: Float): Int =
        proRenderer.renderStroke(
            canvas = canvas,
            strokeId = null,
            points = activeWetPoints,
            predicted = activeWetPredicted,
            tool = activeWetBrush.tool,
            colorHex = activeWetColor,
            baseWidth = activeWetBrush.baseWidth,
            rawParams = activeWetBrushParams,
            shapeType = activeWetShapeType,
            safeZoom = safeZoom,
            measurementUnit = precisionGuides.measurementUnit,
            scaleFactor = precisionGuides.scaleFactor,
            isDarkCanvas = isDarkMode,
            alreadyResampled = activeWetAlreadyResampled,
        )

    private fun drawProStudioGuidesWorld(canvas: Canvas, visibleWorld: BoundingBox, safeZoom: Float): Int {
        var calls = 0
        val invZ = 1f / safeZoom.coerceAtLeast(0.15f)
        if (symmetryConfig.mode != SymmetryMode.OFF) {
            symmetryGuidePaint.strokeWidth = 1.8f * invZ
            val cx = symmetryConfig.centerX
            val cy = symmetryConfig.centerY
            val extent = maxOf(visibleWorld.width, visibleWorld.height) * 1.2f
            when (symmetryConfig.mode) {
                SymmetryMode.VERTICAL -> {
                    canvas.drawLine(cx, cy - extent, cx, cy + extent, symmetryGuidePaint); calls++
                }
                SymmetryMode.HORIZONTAL -> {
                    canvas.drawLine(cx - extent, cy, cx + extent, cy, symmetryGuidePaint); calls++
                }
                SymmetryMode.QUADRANT_4X -> {
                    canvas.drawLine(cx, cy - extent, cx, cy + extent, symmetryGuidePaint)
                    canvas.drawLine(cx - extent, cy, cx + extent, cy, symmetryGuidePaint)
                    calls += 2
                }
                SymmetryMode.RADIAL, SymmetryMode.MANDALA_KALEIDOSCOPE -> {
                    val axes = symmetryConfig.radialAxes.coerceIn(3, 16)
                    for (k in 0 until axes) {
                        val ang = (2.0 * kotlin.math.PI * k / axes).toFloat()
                        canvas.drawLine(
                            cx - cos(ang) * extent, cy - sin(ang) * extent,
                            cx + cos(ang) * extent, cy + sin(ang) * extent,
                            symmetryGuidePaint,
                        )
                        calls++
                    }
                }
                SymmetryMode.OFF -> Unit
            }
        }
        if (precisionGuides.compassVisible) {
            guideOverlayPaint.strokeWidth = 1.8f * invZ
            val r = precisionGuides.compassRadiusWorld.coerceAtLeast(16f)
            canvas.drawCircle(precisionGuides.compassCenterX, precisionGuides.compassCenterY, r, guideOverlayPaint)
            canvas.drawLine(
                precisionGuides.compassCenterX, precisionGuides.compassCenterY,
                precisionGuides.compassCenterX + r, precisionGuides.compassCenterY,
                guideOverlayPaint,
            )
            calls += 2
        }
        if (precisionGuides.protractorVisible) {
            guideOverlayPaint.strokeWidth = 1.6f * invZ
            val r = 160f * invZ
            reusableRect.set(-r, -r, r, r)
            canvas.drawArc(reusableRect, 180f, 180f, false, guideOverlayPaint)
            calls++
        }
        if (precisionGuides.frenchCurveVisible) {
            guideOverlayPaint.strokeWidth = 1.8f * invZ
            val s = 140f * invZ
            frenchCurvePath.reset()
            frenchCurvePath.moveTo(-s * 1.4f, s * 0.6f)
            frenchCurvePath.cubicTo(-s * 0.6f, -s * 1.3f, s * 0.4f, s * 1.1f, s * 1.4f, -s * 0.5f)
            canvas.drawPath(frenchCurvePath, guideOverlayPaint)
            calls++
        }
        return calls
    }

    private fun drawPageTemplate(canvas: Canvas, rect: RectF, template: PageTemplate, safeZoom: Float): Int {
        var calls = 0
        gridPaint.color = if (isDarkMode) 0x2694A3B8 else 0x33475569
        gridPaint.strokeWidth = 1f / safeZoom.coerceAtLeast(0.3f)
        val step = DynamicGridEngine.computeEffectiveStep(28f, safeZoom, minScreenSpacingPx = 16f)
        when (template) {
            PageTemplate.BLANK, PageTemplate.CUSTOM -> Unit
            PageTemplate.LINED -> {
                var y = rect.top + 56f
                while (y < rect.bottom - 24f) { canvas.drawLine(rect.left + 24f, y, rect.right - 24f, y, gridPaint); y += step; calls++ }
            }
            PageTemplate.GRID -> {
                var x = rect.left + step; while (x < rect.right) { canvas.drawLine(x, rect.top, x, rect.bottom, gridPaint); x += step; calls++ }
                var y = rect.top + step; while (y < rect.bottom) { canvas.drawLine(rect.left, y, rect.right, y, gridPaint); y += step; calls++ }
            }
            PageTemplate.DOTTED -> {
                val r = 1.4f / safeZoom.coerceAtLeast(0.35f)
                var x = rect.left + step
                while (x < rect.right - 12f) {
                    var y = rect.top + step
                    while (y < rect.bottom - 12f) { canvas.drawCircle(x, y, r, gridPaint); y += step; calls++ }
                    x += step
                }
            }
            PageTemplate.CORNELL -> {
                val cueX = rect.left + rect.width() * 0.28f
                val summaryY = rect.bottom - rect.height() * 0.16f
                canvas.drawLine(cueX, rect.top + 64f, cueX, summaryY, gridPaint)
                canvas.drawLine(rect.left, summaryY, rect.right, summaryY, gridPaint)
                calls += 2
                var y = rect.top + 72f
                while (y < summaryY - 12f) { canvas.drawLine(cueX + 12f, y, rect.right - 20f, y, gridPaint); y += step; calls++ }
            }
            PageTemplate.MUSIC -> {
                var staffTop = rect.top + 64f
                while (staffTop + 40f < rect.bottom - 32f) {
                    for (line in 0 until 5) {
                        val y = staffTop + line * 9f
                        canvas.drawLine(rect.left + 32f, y, rect.right - 32f, y, gridPaint); calls++
                    }
                    staffTop += 86f
                }
            }
            PageTemplate.ISOMETRIC_30 -> calls += drawFallbackEndlessGrid(canvas, BoundingBox(rect.left, rect.top, rect.right, rect.bottom), safeZoom)
        }
        return calls
    }

    private fun drawFallbackEndlessGrid(canvas: Canvas, visibleWorld: BoundingBox, safeZoom: Float): Int {
        var calls = 0
        val geom = DynamicGridEngine.generateGeometry(visibleWorld, gridConfig, scale = safeZoom)
        val baseRgb = if (isDarkMode) 0x0094A3B8 else 0x00475569
        val alpha = (gridConfig.opacity * 255).toInt().coerceIn(0, 255)
        gridPaint.color = (alpha shl 24) or baseRgb
        gridPaint.strokeWidth = 1.2f / safeZoom.coerceAtLeast(0.08f)
        for (line in geom.lines) { canvas.drawLine(line.x1, line.y1, line.x2, line.y2, gridPaint); calls++ }
        val dotRadius = 1.7f / safeZoom.coerceAtLeast(0.08f)
        for (dot in geom.dots) { canvas.drawCircle(dot.x, dot.y, dotRadius, gridPaint); calls++ }
        return calls
    }

    private fun drawRulerOverlay(canvas: Canvas) {
        val rad = Math.toRadians(rulerState.angleDegrees.toDouble())
        val dx = cos(rad).toFloat() * 900f
        val dy = sin(rad).toFloat() * 900f
        canvas.drawLine(rulerState.centerX - dx, rulerState.centerY - dy, rulerState.centerX + dx, rulerState.centerY + dy, rulerPaint)
    }
}
