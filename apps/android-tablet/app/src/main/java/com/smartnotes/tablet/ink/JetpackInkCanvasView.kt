package com.smartnotes.tablet.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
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
import com.smartnotes.engine.smart.RecognizedShapeKind
import com.smartnotes.engine.smart.ShapeHoldDetector
import com.smartnotes.engine.smart.ShapeSnapClassifier
import com.smartnotes.engine.smart.ShapeSnapRecognizer
import com.smartnotes.engine.smart.ShapeSnapResult
import com.smartnotes.engine.smart.SmartTapeBlock
import com.smartnotes.engine.smart.toShapeType
import com.smartnotes.engine.spatial.CanvasViewportController
import com.smartnotes.engine.spatial.SpatialRTree
import com.smartnotes.engine.spatial.ViewportConstraints
import com.smartnotes.engine.stylus.FingerInputMode
import com.smartnotes.engine.stylus.FocusPenInputController
import com.smartnotes.engine.stylus.HapticCue
import com.smartnotes.engine.stylus.HoverCursorState
import com.smartnotes.engine.stylus.PenAction
import com.smartnotes.engine.tools.CadSnapEngine
import com.smartnotes.engine.tools.PrecisionGuidesState
import com.smartnotes.engine.tools.RulerAndProtractor
import com.smartnotes.engine.tools.RulerState
import com.smartnotes.engine.tools.SymmetryConfig
import com.smartnotes.engine.tools.SymmetryMode
import com.smartnotes.tablet.data.local.CanvasTextLabelEntity
import com.smartnotes.tablet.pdf.AndroidPdfiumRenderer
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class CanvasPerfMetrics(
    val fps: Int = 120,
    val frameMs: Float = 2.0f,
    val drawCalls: Int = 1,
)

/**
 * Native 120Hz Hardware-Accelerated Canvas Surface for Xiaomi Pad 8 Pro + Focus Pen Pro.
 *
 * All 5 Field Fixes integrated:
 * 1. GPU AGSL RuntimeShader endless grid + O(1) LOD + cached stroke Paths + zero onDraw allocations + FPS HUD
 * 2. Interactive MathResultObject selection, drag-move, 4-corner resize, rotation handle, Lasso & Eraser deletion
 * 3. Sharp Miter corners (Paint.Join.MITER, lineTo + close) for snapped Squares, Rectangles & Triangles
 * 4. Scribble-to-Erase disabled in SKETCH/DRAWING and OFF by default (Notebook writing pens only when enabled)
 * 5. Full Pressure/Tilt/Barrel-Roll multi-brush physics + Smudge pigment sampling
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bridge = FocusPenAndroidBridge(this, controller)
    private val renderView = UnifiedCanvasRenderView(context, onPerfMetrics)
    val viewportController = CanvasViewportController()

    private var activeStrokePointerId: Int? = null
    private var activeStrokeStartMs: Long = 0L
    private var activeStrokePageIndex: Int? = null
    private var activeStrokePageBounds: BoundingBox? = null
    private val activeRawPoints = mutableListOf<StrokePoint>()
    private var predictedWorldPoint: Pair<Float, Float>? = null
    private var activeSmudgeColorHex: String? = null

    // Fix 3 & 4: Live Shape Snap (450ms hold, 14dp jitter tolerance, live resize/rotate before lift)
    private var pendingHoldRunnable: Runnable? = null
    private var activeSnappedShape: ShapeSnapResult? = null
    private val shapeHoldDetector = ShapeHoldDetector(
        jitterTolerancePx = 14f * resources.displayMetrics.density,
        minArcLengthPx = 24f * resources.displayMetrics.density,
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

    // Fix 2: Interactive MathResultObject transform gesture state
    private enum class LabelTransformOp { NONE, MOVE, RESIZE, ROTATE }
    private var activeLabelOp: LabelTransformOp = LabelTransformOp.NONE
    private var activeLabelSnapshot: CanvasTextLabelEntity? = null
    private var latestLabelDuringDrag: CanvasTextLabelEntity? = null
    private var labelDragStartWorldX: Float = 0f
    private var labelDragStartWorldY: Float = 0f

    // Bug 5: Interactive AI Note Card transform gesture state (move + corner/edge resize)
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

    // Multi-touch navigation state machine
    private enum class TouchMode { NONE, DRAWING, ONE_FINGER_PAN, TWO_FINGER_TRANSFORM, LABEL_TRANSFORM, AI_CARD_TRANSFORM }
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
    var scribbleToEraseEnabled: Boolean = false // Fix 4: OFF by default!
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
            renderView.invalidate()
        }
    var selectedMathLabelId: String? = null
        set(value) {
            field = value
            renderView.selectedMathLabelId = value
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
            renderView.invalidate()
        }
    var pinnedAiCards: List<PinnedAiNoteCard> = emptyList()
        set(value) {
            field = value
            renderView.pinnedAiCards = value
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

    fun updateSceneContent(
        layers: List<CanvasLayer>,
        rTree: SpatialRTree<VectorStroke>,
        clearPathCache: Boolean = false,
    ) {
        if (clearPathCache) renderView.clearPathCache()
        renderView.layers = layers
        renderView.rTree = rTree
        renderView.invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val actionMasked = event.actionMasked
        val actionIdx = event.actionIndex

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0
        ) {
            cancelActiveStroke()
            cancelTapeLongPress()
            resetTouchMode()
            return true
        }

        if (eyedropperActive && (actionMasked == MotionEvent.ACTION_DOWN || actionMasked == MotionEvent.ACTION_MOVE)) {
            sampleColorAtScreenPoint(event.getX(actionIdx), event.getY(actionIdx))
            return true
        }

        val primaryToolType = event.getToolType(actionIdx)
        val isStylusEvent = primaryToolType == MotionEvent.TOOL_TYPE_STYLUS ||
            primaryToolType == MotionEvent.TOOL_TYPE_ERASER
        val isLargePalm = !isStylusEvent &&
            (primaryToolType == MotionEvent.TOOL_TYPE_UNKNOWN ||
                event.getTouchMajor(actionIdx) >= FocusPenInputController.PALM_TOUCH_MAJOR_THRESHOLD_PX)
        if (isLargePalm) return true

        // Bug 5: Active AI Note Card handle drag (move / corner & edge resize)
        if (touchMode == TouchMode.AI_CARD_TRANSFORM) {
            handleAiCardTransformEvent(event)
            return true
        }
        // Fix 2: Active MathResultObject handle drag (move / corner resize / rotate)
        if (touchMode == TouchMode.LABEL_TRANSFORM) {
            handleLabelTransformEvent(event)
            return true
        }
        if (actionMasked == MotionEvent.ACTION_DOWN && event.pointerCount == 1 && !isEraserTool(activeBrushPreset.tool)) {
            if (tryStartSelectedAiCardTransform(event.x, event.y)) {
                return true
            }
            if (tryStartSelectedLabelHandleTransform(event.x, event.y)) {
                return true
            }
        }

        // Multi-finger (2+) ALWAYS drives Pinch-Zoom, Pan, 2-finger Undo, 3-finger Redo
        if (event.pointerCount >= 2 || touchMode == TouchMode.TWO_FINGER_TRANSFORM) {
            if (touchMode == TouchMode.DRAWING) cancelActiveStroke()
            cancelTapeLongPress()
            handleMultiFingerEvent(event)
            return true
        }

        if (isStylusEvent && activeBrushPreset.tool != BrushTool.HAND_PAN) {
            viewportController.stopFling()
            handleDrawingTouchEvent(event, isStylus = true)
            return true
        }

        val settings = controller.getSettings()
        val allowFingerDrawing = settings.fingerInputMode == FingerInputMode.DRAW_WITH_FINGER &&
            activeBrushPreset.tool != BrushTool.HAND_PAN
        if (allowFingerDrawing && !isStylusEvent) {
            viewportController.stopFling()
            handleDrawingTouchEvent(event, isStylus = false)
            return true
        }

        val allowOneFingerPan = activeBrushPreset.tool == BrushTool.HAND_PAN ||
            settings.fingerInputMode == FingerInputMode.PAN_CANVAS
        if (allowOneFingerPan) {
            handleSinglePointerPanOrObjectTap(event)
            return true
        }

        if (actionMasked == MotionEvent.ACTION_UP) {
            findAiCardAtScreen(event.x, event.y)?.let { onAiCardSelected(it.cardId); return true }
            findMathLabelAtScreen(event.x, event.y)?.let { onMathLabelSelected(it.id); return true }
            if (documentMode == DocumentMode.NOTEBOOK) {
                findSmartTapeAtScreen(event.x, event.y)?.let { onSmartTapeTapped(it) }
            }
        }
        return true
    }

    // --- Bug 5: Interactive AI Note Card Hit-Test, Drag-Move & Corner/Edge Resize ---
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

    // --- Fix 2: Interactive MathResultObject Hit-Test & Transform (Move / 4-Corner Resize / Rotate) ---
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

        // Check top rotation handle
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

        // Check 4 corner resize handles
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

        // Dragging inside the selected bounding box moves the Math result smoothly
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
                        if (abs(deg) <= 6f) deg = 0f // snap to 0°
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

    private fun handleDrawingTouchEvent(event: MotionEvent, isStylus: Boolean) {
        val pointerIdx = if (activeStrokePointerId != null) {
            event.findPointerIndex(activeStrokePointerId!!).takeIf { it >= 0 } ?: event.actionIndex
        } else {
            event.actionIndex
        }
        val pointerId = event.getPointerId(pointerIdx)
        val sx = event.getX(pointerIdx)
        val sy = event.getY(pointerIdx)

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tapeTapDownX = sx; tapeTapDownY = sy; tapeTapDownMs = event.eventTime; tapeLongPressFired = false
            if (documentMode == DocumentMode.NOTEBOOK && !isEraserTool(activeBrushPreset.tool)) {
                findSmartTapeAtScreen(sx, sy)?.let { armTapeLongPress(it, sx, sy) }
            }
        } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (hypot(sx - tapeTapDownX, sy - tapeTapDownY) > 12f * resources.displayMetrics.density) {
                cancelTapeLongPress()
            }
        }

        if (isStylus) {
            val actions = bridge.onTouchEvent(event)
            if (actions.isNotEmpty()) onPenActions(actions)
            for (action in actions) {
                when (action) {
                    is PenAction.StrokeStart -> onDrawStart(pointerId, action.x, action.y, action.mappedPressure, action.tiltRadians, action.orientationRadians, action.timestampMs)
                    is PenAction.StrokeMove -> onDrawMove(action.x, action.y, action.mappedPressure, action.tiltRadians, action.orientationRadians, action.timestampMs, action.predictedX, action.predictedY)
                    is PenAction.StrokeEnd -> onDrawEnd(action.x, action.y, action.timestampMs)
                    is PenAction.StrokeCancel -> { cancelActiveStroke(); touchMode = TouchMode.NONE }
                    else -> Unit
                }
            }
            return
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDrawStart(
                pointerId,
                sx,
                sy,
                event.getPressure(pointerIdx).takeIf { it > 0.05f } ?: 0.65f,
                event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx),
                event.eventTime,
            )
            MotionEvent.ACTION_MOVE -> if (activeStrokePointerId == pointerId) {
                for (h in 0 until event.historySize) {
                    onDrawMove(
                        event.getHistoricalX(pointerIdx, h),
                        event.getHistoricalY(pointerIdx, h),
                        event.getHistoricalPressure(pointerIdx, h).takeIf { it > 0.05f } ?: 0.65f,
                        event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIdx, h),
                        event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx, h),
                        event.getHistoricalEventTime(h),
                        null,
                        null,
                    )
                }
                onDrawMove(
                    sx,
                    sy,
                    event.getPressure(pointerIdx).takeIf { it > 0.05f } ?: 0.65f,
                    event.getAxisValue(MotionEvent.AXIS_TILT, pointerIdx),
                    event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIdx),
                    event.eventTime,
                    null,
                    null,
                )
            }
            MotionEvent.ACTION_UP -> if (activeStrokePointerId == pointerId) onDrawEnd(sx, sy, event.eventTime)
            MotionEvent.ACTION_CANCEL -> { cancelActiveStroke(); touchMode = TouchMode.NONE }
        }
    }

    private fun onDrawStart(
        pointerId: Int, screenX: Float, screenY: Float, pressure: Float, tilt: Float, rot: Float, timestampMs: Long,
    ) {
        // Auto-hide any open popovers / drawers & trigger auto-minimise dock immediately when stylus touches canvas
        onCanvasDrawTouchStart()

        // ColorDrop / Flood Fill tool triggers immediately on tap
        if (activeBrushPreset.tool == BrushTool.FLOOD_FILL) {
            val (wx, wy) = viewportController.screenToWorld(screenX, screenY)
            onFloodFillTapped(wx, wy)
            touchMode = TouchMode.NONE
            return
        }

        // Bug 3: Strict NOTEBOOK page boundary check on ACTION_DOWN (SKETCH & DRAWING remain endless)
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
                    // Reject starting ink/tape completely outside any Notebook page (zero wet ink, zero stroke)
                    cancelActiveStroke()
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
        appendWorldSample(screenX, screenY, pressure, tilt, rot, timestampMs)
        predictedWorldPoint = null

        // Fix 5: Smudge tool samples pigment from the stroke directly underneath start point
        activeSmudgeColorHex = if (activeBrushPreset.tool == BrushTool.SMUDGE_BLEND && activeRawPoints.isNotEmpty()) {
            val p0 = activeRawPoints.first()
            renderView.rTree?.queryPoint(p0.x, p0.y, radius = activeBrushPreset.baseWidth)?.lastOrNull()?.payload?.color
                ?: activeColorHex
        } else {
            null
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
        val liveShape = activeSnappedShape
        if (liveShape != null) {
            val (rawWx, rawWy) = viewportController.screenToWorld(screenX, screenY)
            val (wx, wy) = clampIfNotebook(rawWx, rawWy)
            val adjusted = ShapeSnapClassifier.adjustLiveShape(liveShape, wx, wy)
            activeSnappedShape = clampShapeIfNotebook(adjusted)
            updateLiveWetInkOverlay()
            return
        }

        appendWorldSample(screenX, screenY, pressure, tilt, rot, timestampMs)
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

    private fun onDrawEnd(screenX: Float, screenY: Float, timestampMs: Long) {
        if (touchMode != TouchMode.DRAWING && activeRawPoints.isEmpty() && activeSnappedShape == null) {
            cancelActiveStroke()
            touchMode = TouchMode.NONE
            return
        }
        shapeHoldDetector.onUpOrCancel()
        cancelTapeLongPress()
        if (tapeLongPressFired) {
            cancelActiveStroke(); touchMode = TouchMode.NONE; return
        }

        val dragDist = hypot(screenX - tapeTapDownX, screenY - tapeTapDownY)
        val elapsed = timestampMs - tapeTapDownMs
        if (!isEraserTool(activeBrushPreset.tool) && dragDist < 14f * resources.displayMetrics.density && elapsed < 380L) {
            // Bug 5: Short tap directly on an AI Note Card selects it cleanly
            val hitAi = findAiCardAtScreen(screenX, screenY)
            if (hitAi != null) {
                cancelActiveStroke(); touchMode = TouchMode.NONE
                onAiCardSelected(hitAi.cardId)
                return
            }
            // Fix 2: Tap on a MathResultObject selects it (for Text / Lasso / tap)
            if (activeBrushPreset.tool == BrushTool.TEXT_TOOL || activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO) {
                val hitLabel = findMathLabelAtScreen(screenX, screenY)
                cancelActiveStroke(); touchMode = TouchMode.NONE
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
                    cancelActiveStroke(); touchMode = TouchMode.NONE
                    onSmartTapeTapped(tape)
                    return
                }
            }
        }

        commitActiveVectorStroke()
        touchMode = TouchMode.NONE
        onCanvasDrawTouchEnd()
    }

    private fun triggerLiveShapeSnap() {
        if (!shapeSnapEnabled || activeRawPoints.size < 8) return
        val zoom = viewportController.viewport.zoom.coerceAtLeast(0.08f)
        val minArcWorld = (24f * resources.displayMetrics.density) / zoom
        val closeFloorWorld = (40f * resources.displayMetrics.density) / zoom
        val classified = ShapeSnapClassifier.classify(activeRawPoints, minArcWorld, closeFloorWorld) ?: return

        activeSnappedShape = clampShapeIfNotebook(classified)
        predictedWorldPoint = null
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
                    if (hypot(event.x - oneFingerStartX, event.y - oneFingerStartY) > 12f * resources.displayMetrics.density) {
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
                    if (totalMove < 14f * resources.displayMetrics.density && elapsed < 380L) {
                        // Bug 5: Short finger/Hand tap on AI Note Card selects it; tap outside deselects!
                        val hitAi = findAiCardAtScreen(event.x, event.y)
                        if (hitAi != null) {
                            onMathLabelSelected(null)
                            onAiCardSelected(hitAi.cardId)
                            resetTouchMode(); return
                        } else if (selectedAiCardId != null) {
                            onAiCardSelected(null)
                        }
                        // Fix 2: Short finger tap on MathResultObject selects it; tap outside deselects!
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
            cancelActiveStroke()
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
                val tapSlopPx = 28f * resources.displayMetrics.density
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
    ) {
        var (rawWx, rawWy) = if (rulerState.visible && activeRawPoints.isNotEmpty()) {
            val start = activeRawPoints.first()
            val (sx0, sy0) = viewportController.worldToScreen(start.x, start.y)
            val proj = RulerAndProtractor.projectStrokePoint(sx0, sy0, screenX, screenY, rulerState)
            viewportController.screenToWorld(proj.projectedX, proj.projectedY)
        } else {
            viewportController.screenToWorld(screenX, screenY)
        }
        // CAD-Lite Snap & Compass Arc projection (Sketch & Drawing modes)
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
        activeRawPoints += StrokePoint(wx, wy, pressure, tilt, rot, (timestampMs - activeStrokeStartMs).coerceAtLeast(0L))
    }

    private fun updateLiveWetInkOverlay() {
        val snapped = activeSnappedShape
        renderView.activeWetPoints = snapped?.snappedPoints ?: activeRawPoints.toList()
        renderView.activeWetPredicted = if (snapped != null) null else predictedWorldPoint
        renderView.activeWetBrush = activeBrushPreset
        renderView.activeWetBrushParams = activeToolConfig.params
        renderView.activeWetColor = activeSmudgeColorHex
            ?: if (activeBrushPreset.tool == BrushTool.CONSTRUCTION_LINE) "#38BDF8CC" else activeColorHex
        renderView.activeWetShapeType = snapped?.kind?.toShapeType() ?: ShapeType.FREEHAND
        renderView.invalidate()
    }

    private fun cancelActiveStroke() {
        shapeHoldDetector.onUpOrCancel()
        activeStrokePointerId = null
        activeStrokePageIndex = null
        activeStrokePageBounds = null
        activeSnappedShape = null
        activeSmudgeColorHex = null
        activeRawPoints.clear()
        predictedWorldPoint = null
        renderView.activeWetPoints = emptyList()
        renderView.activeWetPredicted = null
        renderView.activeWetPageIndex = null
        renderView.activeWetShapeType = ShapeType.FREEHAND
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
            cancelActiveStroke(); return
        }

        // Semantic Lasso selects strokes, MathResultObjects AND AI Note Cards!
        if (activeBrushPreset.tool == BrushTool.SEMANTIC_LASSO) {
            val lassoBox = BoundingBox.fromPoints(activeRawPoints)
            val hitStrokes = renderView.rTree?.query(lassoBox)?.map { it.id }?.toSet() ?: emptySet()
            val hitLabels = canvasTextLabels.filter { it.worldBoundingBox().intersects(lassoBox) }.map { it.id }.toSet()
            val hitAiCards = visibleAiCards().filter { it.worldBoundingBox().intersects(lassoBox) }.map { it.cardId }.toSet()
            cancelActiveStroke()
            onLassoSelectionChanged(hitStrokes, hitLabels, hitAiCards)
            return
        }

        if (activeBrushPreset.tool == BrushTool.SMART_TAPE) {
            val box = BoundingBox.fromPoints(activeRawPoints)
            cancelActiveStroke()
            if (documentMode == DocumentMode.NOTEBOOK && (box.width >= 10f || box.height >= 10f)) {
                onSmartTapeCreated(box.expandBy(10f))
            }
            return
        }

        // Eraser deletes touched Smart Tapes, MathResultObjects AND AI Note Cards!
        if (isEraserTool(activeBrushPreset.tool)) {
            val eraseBox = BoundingBox.fromPoints(activeRawPoints).expandBy(activeBrushPreset.baseWidth)
            if (documentMode == DocumentMode.NOTEBOOK) {
                for (tape in smartTapes) {
                    if (tape.bbox.intersects(eraseBox)) onSmartTapeDeletedByEraser(tape.tapeId)
                }
            }
            for (lbl in canvasTextLabels) {
                if (lbl.worldBoundingBox().intersects(eraseBox)) onMathLabelDeletedByEraser(lbl.id)
            }
            for (card in visibleAiCards()) {
                if (card.worldBoundingBox().intersects(eraseBox)) onAiCardDeletedByEraser(card.cardId)
            }
        }

        val shapeType = snapped?.kind?.toShapeType() ?: ShapeType.FREEHAND
        // Fix 3: NEVER run freehand stabilizer/smoother on snapped vector shapes/polygons!
        var finalPoints = snapped?.snappedPoints
            ?: BrushEngine.stabilizeStroke(activeRawPoints, activeBrushPreset.stabilizerStrength)

        // Fix 4: Strict Scribble-to-Erase ONLY in NOTEBOOK + ONLY if explicitly enabled + ONLY on writing pens!
        val isWritingPen = activeBrushPreset.tool in setOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.BALLPOINT_PEN,
            BrushTool.TECHNICAL_PEN,
        )
        if (snapped == null &&
            scribbleToEraseEnabled &&
            documentMode == DocumentMode.NOTEBOOK &&
            isWritingPen
        ) {
            val maxHWorld = (45f * resources.displayMetrics.density) / viewportController.viewport.zoom.coerceAtLeast(0.5f)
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
                cancelActiveStroke()
                bridge.triggerHaptic(HapticCue.TOOL_TOGGLE)
                onStrokeCommitted(eraseStroke)
                return
            }
        }

        if (activeBrushPreset.tool == BrushTool.LIQUIFY_TOOL || activeBrushPreset.tool == BrushTool.FLOOD_FILL || activeBrushPreset.tool == BrushTool.TEXT_TOOL) {
            if (activeBrushPreset.tool == BrushTool.LIQUIFY_TOOL) {
                renderView.clearPathCache()
            }
            cancelActiveStroke()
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
            cancelActiveStroke()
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
        cancelActiveStroke()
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
        val actions = bridge.onHoverEvent(event)
        for (action in actions) {
            if (action is PenAction.HoverUpdated) {
                renderView.hoverCursor = action.cursor.copy(
                    brushPreviewRadiusPx = (activeBrushPreset.baseWidth * viewportController.viewport.zoom * 0.5f)
                        .coerceAtLeast(3f),
                )
                renderView.invalidate()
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
 * Zero-Allocation Hardware-Accelerated Renderer:
 * - Fix 1: Single-draw-call GPU AGSL RuntimeShader endless grid + cached stroke Paths + FPS/Frame-ms profiler
 * - Fix 2: Transform Bounding Box + 4 corner resize handles + top rotate handle for selected MathResultObject
 * - Fix 3: Dedicated sharp Miter Paint (Paint.Join.MITER, miter=10f, Paint.Cap.SQUARE) for polygons
 */
private class UnifiedCanvasRenderView(
    context: Context,
    private val onPerfMetrics: (CanvasPerfMetrics) -> Unit,
) : View(context) {
    // Fix 1 + Pro Studio: Compiled ONCE outside onDraw!
    private val gpuGridShader = EndlessGridShaderRenderer()
    private val proRenderer = ProStrokeRenderer()
    private val reusableRect = RectF()
    private val frenchCurvePath = Path()
    private val layerSavePaint = Paint()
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

    // Pre-allocated Paints (ZERO allocations inside onDraw!)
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
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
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

    var viewport: CameraViewport = CameraViewport()
    var rotationDegrees: Float = 0f
    var documentMode: DocumentMode = DocumentMode.SKETCH
    var notebookPages: List<NotebookPage> = emptyList()
    var layers: List<CanvasLayer> = emptyList()
    var rTree: SpatialRTree<VectorStroke>? = null
    var gridConfig: GridConfig = GridConfig()
    var rulerState: RulerState = RulerState()
    var symmetryConfig: SymmetryConfig = SymmetryConfig()
    var precisionGuides: PrecisionGuidesState = PrecisionGuidesState()
    var hoverCursor: HoverCursorState = HoverCursorState()
    var isDarkMode: Boolean = true
    var trackPerfHud: Boolean = false

    var activeWetPoints: List<StrokePoint> = emptyList()
    var activeWetPredicted: Pair<Float, Float>? = null
    var activeWetPageIndex: Int? = null
    var activeWetBrush: BrushPreset = BrushEngine.defaultPreset(BrushTool.TECHNICAL_PEN)
    var activeWetBrushParams: StrokeBrushParams = ProBrushEngine.defaultToolConfig(BrushTool.TECHNICAL_PEN).params
    var activeWetColor: String = "#F8FAFCFF"
    var activeWetShapeType: ShapeType = ShapeType.FREEHAND
    var selectedStrokeIds: Set<String> = emptySet()
    var selectedMathLabelId: String? = null
    var selectedAiCardId: String? = null
    var selectedAiCardIds: Set<String> = emptySet()
    var smartTapes: List<SmartTapeBlock> = emptyList()
    var canvasTextLabels: List<CanvasTextLabelEntity> = emptyList()
    var pinnedAiCards: List<PinnedAiNoteCard> = emptyList()
    private var pdfFirstPageBitmap: Bitmap? = null

    private var lastFrameStartNanos: Long = 0L
    private var lastPerfEmitMs: Long = 0L

    fun clearPathCache() {
        proRenderer.clearCache()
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

        // Fix 1: Endless Canvas GPU AGSL RuntimeShader rendered in 1 draw call BEFORE camera matrix!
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
        val aiLayerVisible = layers.firstOrNull { it.kind == LayerKind.AI_NOTES }?.visible ?: true

        if (documentMode == DocumentMode.NOTEBOOK) {
            // Bug 3: Strict per-page rendering & clipRect in NOTEBOOK mode (dry ink, wet ink, labels, tapes, AI cards)
            val pageEntries = NotebookPageLayout.allPageBounds(notebookPages)
            val visibleStrokes = tree?.query(visibleWorld)?.map { it.payload } ?: emptyList()
            val sortedLayers = layers.sortedBy { it.order }

            pageFillPaint.color = if (isDarkMode) 0xFF161822.toInt() else 0xFFFFFFFF.toInt()
            pageMarginPaint.color = if (isDarkMode) 0xFF1D2030.toInt() else 0xFFF1F5F9.toInt()
            pageBorderPaint.color = if (isDarkMode) 0x338B5CF6 else 0x33334155
            pageBorderPaint.strokeWidth = 1.5f / safeZoom.coerceAtLeast(0.25f)

            for ((page, bounds) in pageEntries) {
                if (!bounds.intersects(visibleWorld)) continue
                val leftExpand = page.widthPt * page.marginLeftRatio
                val rightExpand = page.widthPt * page.marginRightRatio
                reusableRect.set(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)

                canvas.drawRoundRect(reusableRect, 8f, 8f, pageFillPaint); drawCalls++
                if (page.pageIndex == 0 && pdfFirstPageBitmap != null) {
                    val contentRect = RectF(bounds.minX + leftExpand, bounds.minY, bounds.maxX - rightExpand, bounds.maxY)
                    canvas.drawBitmap(pdfFirstPageBitmap!!, null, contentRect, null); drawCalls++
                }
                if (leftExpand > 0f) {
                    canvas.drawRect(bounds.minX, bounds.minY, bounds.minX + leftExpand, bounds.maxY, pageMarginPaint); drawCalls++
                }
                if (rightExpand > 0f) {
                    canvas.drawRect(bounds.maxX - rightExpand, bounds.minY, bounds.maxX, bounds.maxY, pageMarginPaint); drawCalls++
                }
                drawCalls += drawPageTemplate(canvas, reusableRect, page.template, safeZoom)

                // Guaranteed visual clip strictly to pageRect so even thick brush strokes NEVER bleed outside the page!
                canvas.save()
                canvas.clipRect(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)

                val pageStrokesByLayer = visibleStrokes
                    .filter { it.pageIndex == page.pageIndex || (it.pageIndex == null && it.bbox.intersects(bounds)) }
                    .groupBy { it.layerId }
                for (layer in sortedLayers) {
                    if (!layer.visible) continue
                    val layerStrokes = pageStrokesByLayer[layer.layerId] ?: continue
                    drawCalls += drawLayerStrokes(canvas, layer, layerStrokes, safeZoom)
                }

                val pageLabels = canvasTextLabels.filter {
                    it.pageIndex == page.pageIndex || it.worldBoundingBox().intersects(bounds)
                }
                if (pageLabels.isNotEmpty()) {
                    drawCalls += drawMathTextLabels(canvas, pageLabels, safeZoom)
                }

                if (activeWetPoints.isNotEmpty() &&
                    (activeWetPageIndex == page.pageIndex || activeWetPageIndex == null)
                ) {
                    drawCalls += drawLiveWetInk(canvas, safeZoom)
                }

                val pageTapes = smartTapes.filter { it.pageIndex == page.pageIndex }
                if (pageTapes.isNotEmpty()) {
                    tapeBorderPaint.strokeWidth = 2f / safeZoom.coerceAtLeast(0.3f)
                    for (tape in pageTapes) {
                        reusableRect.set(tape.bbox.minX, tape.bbox.minY, tape.bbox.maxX, tape.bbox.maxY)
                        tapeFillPaint.color = if (tape.revealed) 0x1F8B5CF6 else 0xEB8B5CF6.toInt()
                        canvas.drawRoundRect(reusableRect, 8f, 8f, tapeFillPaint)
                        drawCalls++
                        if (tape.revealed) {
                            canvas.drawRoundRect(reusableRect, 8f, 8f, tapeBorderPaint)
                            drawCalls++
                        }
                    }
                }

                if (aiLayerVisible && pinnedAiCards.isNotEmpty()) {
                    val pageCards = pinnedAiCards.filter {
                        it.pageIndex == page.pageIndex || it.worldBoundingBox().intersects(bounds)
                    }
                    if (pageCards.isNotEmpty()) {
                        drawCalls += drawPinnedAiCards(canvas, pageCards, safeZoom)
                    }
                }

                canvas.restore()

                reusableRect.set(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)
                canvas.drawRoundRect(reusableRect, 8f, 8f, pageBorderPaint); drawCalls++
            }
        } else {
            if (!gpuGridDrawn) {
                drawCalls += drawFallbackEndlessGrid(canvas, visibleWorld, safeZoom)
            }

            if (tree != null) {
                val visibleStrokes = tree.query(visibleWorld).map { it.payload }.groupBy { it.layerId }
                for (layer in layers.sortedBy { it.order }) {
                    if (!layer.visible) continue
                    val layerStrokes = visibleStrokes[layer.layerId] ?: continue
                    drawCalls += drawLayerStrokes(canvas, layer, layerStrokes, safeZoom)
                }
            }

            // Fix 2: Interactive MathResultObjects + Transform Bounding Box & Handles
            if (canvasTextLabels.isNotEmpty()) {
                drawCalls += drawMathTextLabels(canvas, canvasTextLabels, safeZoom)
            }

            // Live Wet Ink OR Live Snapped Shape
            if (activeWetPoints.isNotEmpty()) {
                drawCalls += drawLiveWetInk(canvas, safeZoom)
            }

            // Bug 5: Interactive Pinned AI Notes cards
            if (aiLayerVisible && pinnedAiCards.isNotEmpty()) {
                drawCalls += drawPinnedAiCards(canvas, pinnedAiCards, safeZoom)
            }

            // Pro Studio Guides: Symmetry Axes, Compass Arc, Protractor, French Curve
            drawCalls += drawProStudioGuidesWorld(canvas, visibleWorld, safeZoom)
        }

        // Semantic Lasso selection boxes
        if (selectedStrokeIds.isNotEmpty() && tree != null) {
            lassoBoxPaint.strokeWidth = 2f / safeZoom.coerceAtLeast(0.25f)
            for (entry in tree.query(visibleWorld)) {
                if (entry.id in selectedStrokeIds) {
                    val b = entry.bounds.expandBy(6f)
                    reusableRect.set(b.minX, b.minY, b.maxX, b.maxY)
                    canvas.drawRoundRect(reusableRect, 6f, 6f, lassoBoxPaint)
                    drawCalls++
                }
            }
        }

        canvas.restore()

        if (rulerState.visible) {
            drawRulerOverlay(canvas); drawCalls++
        }

        if (hoverCursor.visible) {
            canvas.save()
            canvas.translate(hoverCursor.x, hoverCursor.y)
            canvas.rotate(Math.toDegrees(hoverCursor.orientationRadians.toDouble()).toFloat())
            val r = hoverCursor.brushPreviewRadiusPx
            canvas.drawOval(-r, -r * 0.65f, r, r * 0.65f, hoverPaint)
            canvas.drawLine(-r - 4f, 0f, r + 4f, 0f, hoverPaint)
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

    private fun drawMathTextLabels(canvas: Canvas, labels: List<CanvasTextLabelEntity>, safeZoom: Float): Int {
        var calls = 0
        val invZ = 1f / safeZoom.coerceAtLeast(0.2f)
        for (lbl in labels) {
            val box = lbl.worldBoundingBox()
            canvas.save()
            if (lbl.rotationDeg != 0f) {
                canvas.rotate(lbl.rotationDeg, box.centerX, box.centerY)
            }
            labelTextPaint.color = ColorMath.hexToArgbInt(lbl.colorHex)
            labelTextPaint.textSize = (lbl.fontSizeSp * lbl.scale).coerceIn(10f, 180f)
            canvas.drawText(lbl.text, lbl.worldX, lbl.worldY, labelTextPaint)
            calls++

            if (lbl.id == selectedMathLabelId) {
                reusableRect.set(box.minX, box.minY, box.maxX, box.maxY)
                labelSelBoxPaint.strokeWidth = 2f * invZ
                canvas.drawRect(reusableRect, labelSelBoxPaint)

                // 4 corner resize handles
                val hr = 7f * invZ
                canvas.drawCircle(box.minX, box.minY, hr, handleFillPaint)
                canvas.drawCircle(box.minX, box.minY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.maxX, box.minY, hr, handleFillPaint)
                canvas.drawCircle(box.maxX, box.minY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.maxX, box.maxY, hr, handleFillPaint)
                canvas.drawCircle(box.maxX, box.maxY, hr, labelSelBoxPaint)
                canvas.drawCircle(box.minX, box.maxY, hr, handleFillPaint)
                canvas.drawCircle(box.minX, box.maxY, hr, labelSelBoxPaint)

                // Top rotation handle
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

    private fun drawPinnedAiCards(canvas: Canvas, cards: List<PinnedAiNoteCard>, safeZoom: Float): Int {
        var calls = 0
        val invZ = 1f / safeZoom.coerceAtLeast(0.2f)
        aiCardStrokePaint.strokeWidth = 1.6f * invZ
        aiCardSelStrokePaint.strokeWidth = 2.4f * invZ
        aiCardBgPaint.color = if (isDarkMode) 0xEB181A24.toInt() else 0xF5FFFFFF.toInt()
        aiTitlePaint.color = if (isDarkMode) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt()
        aiBodyPaint.color = if (isDarkMode) 0xFFCBD5E1.toInt() else 0xFF334155.toInt()

        for (card in cards) {
            val box = card.worldBoundingBox()
            val isSelected = card.cardId == selectedAiCardId || card.cardId in selectedAiCardIds

            // Discreet connector line from anchor to card edge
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

                // Header bar
                reusableRect.set(box.minX, box.minY, box.maxX, box.minY + headerH)
                canvas.drawRect(reusableRect, aiCardHeaderPaint)
                aiTitlePaint.textSize = (13.5f * card.scale).coerceIn(10f, 28f)
                canvas.drawText("✨ ${card.title}", box.minX + 12f, box.minY + headerH * 0.68f, aiTitlePaint)
                calls += 2

                // Reflowed multi-line body text inside card width/height
                val bodyFontSize = (11.5f * card.scale).coerceIn(9f, 24f)
                aiBodyPaint.textSize = bodyFontSize
                val lineHeight = bodyFontSize * 1.38f
                val maxTextWidth = (box.width - 24f).coerceAtLeast(40f)
                var textY = box.minY + headerH + lineHeight + 2f
                val maxTextY = box.maxY - 8f

                for (paragraph in card.markdownBody.split('\n')) {
                    if (textY > maxTextY) break
                    var start = 0
                    val pText = paragraph.trimEnd()
                    if (pText.isEmpty()) {
                        textY += lineHeight * 0.6f
                        continue
                    }
                    while (start < pText.length && textY <= maxTextY) {
                        var count = aiBodyPaint.breakText(pText, start, pText.length, true, maxTextWidth, null)
                        if (count <= 0) break
                        // Try breaking cleanly on word boundary if not at end of paragraph
                        if (start + count < pText.length) {
                            val lastSpace = pText.lastIndexOf(' ', start + count - 1)
                            if (lastSpace > start + count / 3) {
                                count = lastSpace - start + 1
                            }
                        }
                        canvas.drawText(pText, start, start + count, box.minX + 12f, textY, aiBodyPaint)
                        calls++
                        start += count
                        while (start < pText.length && pText[start] == ' ') start++
                        textY += lineHeight
                    }
                }
                canvas.restore()
            }

            // Selection handles (4 corners + right/bottom edges) when selected & expanded
            if (card.cardId == selectedAiCardId && !card.isCollapsed) {
                val hr = 6.5f * invZ
                labelSelBoxPaint.strokeWidth = 2f * invZ
                val handles = arrayOf(
                    box.minX to box.minY,
                    box.maxX to box.minY,
                    box.maxX to box.maxY,
                    box.minX to box.maxY,
                    box.maxX to box.centerY,
                    box.centerX to box.maxY,
                )
                for ((hx, hy) in handles) {
                    canvas.drawCircle(hx, hy, hr, handleFillPaint)
                    canvas.drawCircle(hx, hy, hr, labelSelBoxPaint)
                    calls += 2
                }
            }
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

    private fun drawLayerStrokes(canvas: Canvas, layer: CanvasLayer, strokes: List<VectorStroke>, safeZoom: Float): Int {
        var calls = 0
        val colorFilter = ProStrokeRenderer.buildLayerColorMatrixFilter(
            layer.hueShiftDeg, layer.saturationScale, layer.brightnessShift,
        )
        val needsLayerSave = layer.opacity < 0.99f || layer.blendMode != BlendModeType.NORMAL || colorFilter != null
        val saveCount = if (needsLayerSave) {
            layerSavePaint.alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
            layerSavePaint.blendMode = ProStrokeRenderer.toAndroidBlendMode(layer.blendMode)
            layerSavePaint.colorFilter = colorFilter
            canvas.saveLayer(null, layerSavePaint)
        } else {
            -1
        }

        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            calls += proRenderer.renderStroke(
                canvas = canvas,
                strokeId = stroke.strokeId,
                points = stroke.points,
                predicted = null,
                tool = stroke.tool,
                colorHex = stroke.color,
                baseWidth = stroke.baseWidth,
                rawParams = stroke.brushParams,
                shapeType = stroke.shapeType,
                safeZoom = safeZoom,
                layerBlendMode = if (needsLayerSave) BlendModeType.NORMAL else layer.blendMode,
                measurementUnit = precisionGuides.measurementUnit,
                scaleFactor = precisionGuides.scaleFactor,
                isDarkCanvas = isDarkMode,
            )
        }
        if (saveCount >= 0) {
            layerSavePaint.colorFilter = null
            canvas.restoreToCount(saveCount)
        }
        return calls
    }

    private fun drawRulerOverlay(canvas: Canvas) {
        val rad = Math.toRadians(rulerState.angleDegrees.toDouble())
        val dx = cos(rad).toFloat() * 900f
        val dy = sin(rad).toFloat() * 900f
        canvas.drawLine(rulerState.centerX - dx, rulerState.centerY - dy, rulerState.centerX + dx, rulerState.centerY + dy, rulerPaint)
    }
}
