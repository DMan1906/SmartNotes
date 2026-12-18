package com.smartnotes.engine.stylus

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.PressureCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Hardware-level stylus pointer classification mapped from Android MotionEvent tool types.
 */
enum class PointerKind {
    STYLUS,
    STYLUS_ERASER,
    FINGER,
    PALM,
    MOUSE,
}

enum class PointerPhase {
    DOWN,
    MOVE,
    UP,
    CANCEL,
    HOVER_ENTER,
    HOVER_MOVE,
    HOVER_EXIT,
}

enum class SlideGestureTarget {
    BRUSH_WIDTH,
    OPACITY,
    ZOOM,
}

enum class DoublePressAction {
    TOGGLE_ERASER,
    TOGGLE_SEMANTIC_LASSO,
}

enum class FingerInputMode {
    /** 1 finger pans the canvas, 2 fingers pan/zoom, stylus always draws (default on Xiaomi Pad 8 Pro). */
    PAN_CANVAS,
    /** 1 finger completely ignored (maximum palm rejection), 2 fingers pan/zoom, stylus draws. */
    STRICT_PALM_IGNORE,
    /** 1 finger can also draw (handy when testing without Focus Pen Pro). */
    DRAW_WITH_FINGER,
}

enum class HapticCue {
    ANGLE_SNAP,
    SHAPE_SNAP,
    RADIAL_MENU_SELECT,
    PINCH_OPEN_RADIAL,
    TOOL_TOGGLE,
}

data class FocusPenSettings(
    val pressureCurve: PressureCurve = PressureCurve.LINEAR,
    val strictPalmRejection: Boolean = true,
    val fingerInputMode: FingerInputMode = FingerInputMode.PAN_CANVAS,
    val allowCanvasRotation: Boolean = false,
    val slideTarget: SlideGestureTarget = SlideGestureTarget.BRUSH_WIDTH,
    val slideSensitivity: Float = 1.0f,
    val doublePressAction: DoublePressAction = DoublePressAction.TOGGLE_ERASER,
    val gentlePinchOpensRadialMenu: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val doublePressWindowMs: Long = 350L,
)

/**
 * Platform-independent representation of a raw MotionEvent / Hover / Hardware Gesture packet
 * bridged directly from Android's MotionEvent + KeyEvent in FocusPenAndroidBridge.
 */
data class RawPenPacket(
    val pointerId: Int,
    val pointerKind: PointerKind,
    val phase: PointerPhase,
    val x: Float,
    val y: Float,
    val rawPressure: Float, // [0.0..1.0], quantized at 16,384 levels on Focus Pen Pro
    val tiltRadians: Float = 0f, // AXIS_TILT [0..pi/2]
    val orientationRadians: Float = 0f, // AXIS_ORIENTATION (Barrel Roll) [-pi..pi]
    val timestampMs: Long,
    val pointerCount: Int = 1,
    val primaryStylusButtonPressed: Boolean = false,
    val secondaryStylusButtonPressed: Boolean = false,
    val touchMajorPx: Float = 0f,
    val predictedX: Float? = null,
    val predictedY: Float? = null,
)

data class HoverCursorState(
    val visible: Boolean = false,
    val x: Float = 0f,
    val y: Float = 0f,
    val tiltRadians: Float = 0f,
    val orientationRadians: Float = 0f,
    val brushPreviewRadiusPx: Float = 6f,
)

data class RadialMenuState(
    val isOpen: Boolean = false,
    val anchorX: Float = 0f,
    val anchorY: Float = 0f,
)

/**
 * Live sensor telemetry snapshot exposed in Settings -> HyperOS Focus Pen Diagnostics.
 */
data class HyperOsDiagnosticSnapshot(
    val rawPressure: Float = 0f,
    val pressureLevel16384: Int = 0,
    val mappedPressure: Float = 0f,
    val tiltDegrees: Float = 0f,
    val barrelRollDegrees: Float = 0f,
    val isHovering: Boolean = false,
    val lastKeyCode: Int? = null,
    val lastGestureLabel: String = "None",
    val gameTurboInterferenceSuspected: Boolean = false,
    val sampledStrokePoints: Int = 0,
)

/**
 * Domain events emitted by FocusPenInputController for the Ink Engine & Compose UI.
 */
sealed interface PenAction {
    data class StrokeStart(
        val x: Float,
        val y: Float,
        val mappedPressure: Float,
        val tiltRadians: Float,
        val orientationRadians: Float,
        val timestampMs: Long,
    ) : PenAction

    data class StrokeMove(
        val x: Float,
        val y: Float,
        val mappedPressure: Float,
        val tiltRadians: Float,
        val orientationRadians: Float,
        val timestampMs: Long,
        val predictedX: Float? = null,
        val predictedY: Float? = null,
    ) : PenAction

    data class StrokeEnd(val x: Float, val y: Float, val timestampMs: Long) : PenAction
    data object StrokeCancel : PenAction

    data class HoverUpdated(val cursor: HoverCursorState) : PenAction
    data class OpenRadialMenu(val anchorX: Float, val anchorY: Float) : PenAction
    data object CloseRadialMenu : PenAction

    data class AdjustSlideParameter(
        val target: SlideGestureTarget,
        val deltaNormalized: Float,
    ) : PenAction

    data class SwitchTool(val tool: BrushTool) : PenAction
    data object UndoRequested : PenAction
    data object RedoRequested : PenAction
    data class TriggerHaptic(val cue: HapticCue) : PenAction
    data class DiagnosticsUpdated(val snapshot: HyperOsDiagnosticSnapshot) : PenAction
}

/**
 * Core Xiaomi Focus Pen Pro input state machine for Xiaomi Pad 8 Pro (HyperOS).
 *
 * Responsibilities:
 * - Maps 16,384 hardware pressure levels through configurable per-brush curves.
 * - Tracks AXIS_TILT and AXIS_ORIENTATION (barrel roll) + Hover preview cursor.
 * - Handles Gentle Pinch (Radial Menu at tip), Slide Up/Down on barrel, and Double-Press / Primary Button.
 * - Enforces strict Palm Rejection while preserving 2-finger tap Undo & 3-finger tap Redo.
 * - Detects HyperOS Game Turbo interference (constant locked pressure across live strokes).
 */
class FocusPenInputController(
    private var settings: FocusPenSettings = FocusPenSettings(),
    initialTool: BrushTool = BrushTool.TECHNICAL_PEN,
) {
    companion object {
        const val FOCUS_PEN_PRESSURE_LEVELS = 16_384
        const val PALM_TOUCH_MAJOR_THRESHOLD_PX = 80f
        const val MULTI_FINGER_TAP_MAX_DURATION_MS = 280L
        const val GAME_TURBO_MIN_SAMPLES = 18
        const val GAME_TURBO_VARIANCE_EPSILON = 0.0005f

        // Known / configurable HyperOS & Android stylus hardware keycodes
        const val KEYCODE_STYLUS_BUTTON_PRIMARY = 311
        const val KEYCODE_STYLUS_BUTTON_SECONDARY = 312
        const val KEYCODE_FOCUS_PEN_PINCH = 314
    }

    private var activeTool: BrushTool = initialTool
    private var previousDrawingTool: BrushTool = initialTool
    private var activeStrokePointerId: Int? = null
    private var lastStylusX: Float = 0f
    private var lastStylusY: Float = 0f
    private var lastPrimaryButtonPressMs: Long = -1L
    private var radialMenuState = RadialMenuState()

    // Multi-finger tap detection (2-finger Undo, 3-finger Redo)
    private var multiFingerDownMs: Long = -1L
    private var maxFingerCountInGesture: Int = 0
    private var fingerMovedBeyondTapSlop: Boolean = false
    private var fingerDownX: Float = 0f
    private var fingerDownY: Float = 0f

    // Game Turbo interference detector state (tracks whether pressure is suspiciously frozen)
    private val recentStrokePressures = ArrayDeque<Float>(32)
    private var gameTurboDetected: Boolean = false
    private var diagnostics = HyperOsDiagnosticSnapshot()

    fun updateSettings(newSettings: FocusPenSettings) {
        settings = newSettings
    }

    fun getSettings(): FocusPenSettings = settings

    fun getActiveTool(): BrushTool = activeTool

    fun setActiveTool(tool: BrushTool) {
        if (tool != BrushTool.ERASER_STROKE &&
            tool != BrushTool.ERASER_PARTIAL &&
            tool != BrushTool.SEMANTIC_LASSO
        ) {
            previousDrawingTool = tool
        }
        activeTool = tool
    }

    fun getDiagnostics(): HyperOsDiagnosticSnapshot = diagnostics

    fun getRadialMenuState(): RadialMenuState = radialMenuState

    /**
     * Maps normalized raw pressure [0..1] (16,384 hardware steps) through the chosen brush curve.
     */
    fun mapPressure(rawPressure: Float, curve: PressureCurve = settings.pressureCurve): Float {
        val clamped = rawPressure.coerceIn(0f, 1f)
        return when (curve) {
            PressureCurve.LINEAR -> clamped
            // Logarithmic gives softer response at light touch (ideal for shading/sketching)
            PressureCurve.LOGARITHMIC -> (ln(1.0 + 9.0 * clamped) / ln(10.0)).toFloat().coerceIn(0f, 1f)
            // Exponential requires firmer pressure for full width (ideal for crisp calligraphy)
            PressureCurve.EXPONENTIAL -> clamped.toDouble().pow(2.0).toFloat().coerceIn(0f, 1f)
        }
    }

    fun quantizePressureLevel(rawPressure: Float): Int =
        (rawPressure.coerceIn(0f, 1f) * FOCUS_PEN_PRESSURE_LEVELS).roundToInt()

    fun processPointer(packet: RawPenPacket): List<PenAction> {
        val actions = mutableListOf<PenAction>()

        // 1. Strict Palm Rejection for non-stylus input
        if (packet.pointerKind == PointerKind.PALM ||
            (packet.pointerKind == PointerKind.FINGER && packet.touchMajorPx >= PALM_TOUCH_MAJOR_THRESHOLD_PX)
        ) {
            return actions
        }

        if (packet.pointerKind == PointerKind.FINGER) {
            handleFingerGesture(packet, actions)
            return actions
        }

        // 2. Stylus / Stylus-Eraser input
        lastStylusX = packet.x
        lastStylusY = packet.y

        val mappedPressure = mapPressure(packet.rawPressure)
        val tiltDeg = (packet.tiltRadians * 180.0 / PI).toFloat()
        val rollDeg = (packet.orientationRadians * 180.0 / PI).toFloat()

        when (packet.phase) {
            PointerPhase.HOVER_ENTER, PointerPhase.HOVER_MOVE -> {
                val cursor = HoverCursorState(
                    visible = true,
                    x = packet.x,
                    y = packet.y,
                    tiltRadians = packet.tiltRadians,
                    orientationRadians = packet.orientationRadians,
                )
                actions += PenAction.HoverUpdated(cursor)
                updateDiagnostics(
                    rawPressure = packet.rawPressure,
                    mappedPressure = mappedPressure,
                    tiltDeg = tiltDeg,
                    rollDeg = rollDeg,
                    isHovering = true,
                    gestureLabel = "Hover",
                    actions = actions,
                )
            }

            PointerPhase.HOVER_EXIT -> {
                actions += PenAction.HoverUpdated(HoverCursorState(visible = false))
                updateDiagnostics(
                    rawPressure = 0f,
                    mappedPressure = 0f,
                    tiltDeg = tiltDeg,
                    rollDeg = rollDeg,
                    isHovering = false,
                    gestureLabel = "Hover Exit",
                    actions = actions,
                )
            }

            PointerPhase.DOWN -> {
                if (radialMenuState.isOpen) {
                    radialMenuState = RadialMenuState(isOpen = false)
                    actions += PenAction.CloseRadialMenu
                }
                activeStrokePointerId = packet.pointerId
                recordPressureForGameTurboCheck(packet.rawPressure)
                actions += PenAction.StrokeStart(
                    x = packet.x,
                    y = packet.y,
                    mappedPressure = mappedPressure,
                    tiltRadians = packet.tiltRadians,
                    orientationRadians = packet.orientationRadians,
                    timestampMs = packet.timestampMs,
                )
                updateDiagnostics(
                    rawPressure = packet.rawPressure,
                    mappedPressure = mappedPressure,
                    tiltDeg = tiltDeg,
                    rollDeg = rollDeg,
                    isHovering = false,
                    gestureLabel = "Stroke Down",
                    actions = actions,
                )
            }

            PointerPhase.MOVE -> {
                if (activeStrokePointerId == packet.pointerId) {
                    recordPressureForGameTurboCheck(packet.rawPressure)
                    actions += PenAction.StrokeMove(
                        x = packet.x,
                        y = packet.y,
                        mappedPressure = mappedPressure,
                        tiltRadians = packet.tiltRadians,
                        orientationRadians = packet.orientationRadians,
                        timestampMs = packet.timestampMs,
                        predictedX = packet.predictedX,
                        predictedY = packet.predictedY,
                    )
                    updateDiagnostics(
                        rawPressure = packet.rawPressure,
                        mappedPressure = mappedPressure,
                        tiltDeg = tiltDeg,
                        rollDeg = rollDeg,
                        isHovering = false,
                        gestureLabel = "Drawing",
                        actions = actions,
                    )
                }
            }

            PointerPhase.UP -> {
                if (activeStrokePointerId == packet.pointerId) {
                    activeStrokePointerId = null
                    actions += PenAction.StrokeEnd(packet.x, packet.y, packet.timestampMs)
                }
            }

            PointerPhase.CANCEL -> {
                if (activeStrokePointerId == packet.pointerId) {
                    activeStrokePointerId = null
                    actions += PenAction.StrokeCancel
                }
            }
        }

        return actions
    }

    /**
     * Handles Xiaomi Focus Pen Pro Gentle Pinch (squeeze gesture) to open/close the Radial Menu
     * anchored directly at the stylus tip coordinates.
     */
    fun onGentlePinch(anchorX: Float = lastStylusX, anchorY: Float = lastStylusY): List<PenAction> {
        if (!settings.gentlePinchOpensRadialMenu) return emptyList()
        val actions = mutableListOf<PenAction>()
        if (radialMenuState.isOpen) {
            radialMenuState = RadialMenuState(isOpen = false)
            actions += PenAction.CloseRadialMenu
        } else {
            radialMenuState = RadialMenuState(isOpen = true, anchorX = anchorX, anchorY = anchorY)
            actions += PenAction.OpenRadialMenu(anchorX, anchorY)
            if (settings.hapticsEnabled) {
                actions += PenAction.TriggerHaptic(HapticCue.PINCH_OPEN_RADIAL)
            }
        }
        diagnostics = diagnostics.copy(lastGestureLabel = "Gentle Pinch")
        actions += PenAction.DiagnosticsUpdated(diagnostics)
        return actions
    }

    /**
     * Handles Slide Up / Slide Down along the Focus Pen Pro barrel to smoothly adjust
     * brush width, opacity, or canvas zoom.
     */
    fun onBarrelSlide(deltaAxis: Float): List<PenAction> {
        if (abs(deltaAxis) < 0.001f) return emptyList()
        val scaled = (deltaAxis * settings.slideSensitivity).coerceIn(-1f, 1f)
        diagnostics = diagnostics.copy(
            lastGestureLabel = if (scaled > 0) "Barrel Slide Up" else "Barrel Slide Down",
        )
        return listOf(
            PenAction.AdjustSlideParameter(settings.slideTarget, scaled),
            PenAction.DiagnosticsUpdated(diagnostics),
        )
    }

    /**
     * Handles hardware stylus key events (Double-Press / Primary Stylus Button / Focus Pen Pinch).
     */
    fun onHardwareKeyEvent(keyCode: Int, timestampMs: Long): List<PenAction> {
        val actions = mutableListOf<PenAction>()
        diagnostics = diagnostics.copy(lastKeyCode = keyCode)

        when (keyCode) {
            KEYCODE_FOCUS_PEN_PINCH -> {
                actions += onGentlePinch()
            }

            KEYCODE_STYLUS_BUTTON_PRIMARY -> {
                val isDoublePress = lastPrimaryButtonPressMs > 0 &&
                    (timestampMs - lastPrimaryButtonPressMs) <= settings.doublePressWindowMs
                lastPrimaryButtonPressMs = timestampMs
                // Toggle immediately on primary stylus press or double-press per HyperOS Focus Pen UX
                val targetTool = when (settings.doublePressAction) {
                    DoublePressAction.TOGGLE_ERASER ->
                        if (activeTool == BrushTool.ERASER_STROKE) previousDrawingTool else BrushTool.ERASER_STROKE
                    DoublePressAction.TOGGLE_SEMANTIC_LASSO ->
                        if (activeTool == BrushTool.SEMANTIC_LASSO) previousDrawingTool else BrushTool.SEMANTIC_LASSO
                }
                setActiveTool(targetTool)
                actions += PenAction.SwitchTool(targetTool)
                if (settings.hapticsEnabled) {
                    actions += PenAction.TriggerHaptic(HapticCue.TOOL_TOGGLE)
                }
                diagnostics = diagnostics.copy(
                    lastGestureLabel = if (isDoublePress) "Double-Press Toggle" else "Stylus Primary Button",
                )
                actions += PenAction.DiagnosticsUpdated(diagnostics)
            }

            KEYCODE_STYLUS_BUTTON_SECONDARY -> {
                actions += onGentlePinch()
            }

            else -> {
                // Never consume standard keyboard/navigation/text keys (e.g. Backspace, Delete, letters)
            }
        }
        return actions
    }

    private fun handleFingerGesture(packet: RawPenPacket, actions: MutableList<PenAction>) {
        // Strict palm rejection: never emit StrokeStart/Move for finger touches.
        // Only recognize 2-finger tap (Undo) and 3-finger tap (Redo); pan/zoom is handled by viewport gesture detector.
        when (packet.phase) {
            PointerPhase.DOWN -> {
                if (packet.pointerCount >= 2 && multiFingerDownMs < 0) {
                    multiFingerDownMs = packet.timestampMs
                    fingerDownX = packet.x
                    fingerDownY = packet.y
                    fingerMovedBeyondTapSlop = false
                }
                if (packet.pointerCount > maxFingerCountInGesture) {
                    maxFingerCountInGesture = packet.pointerCount
                }
            }

            PointerPhase.MOVE -> {
                if (multiFingerDownMs > 0) {
                    val dist = abs(packet.x - fingerDownX) + abs(packet.y - fingerDownY)
                    if (dist > 36f) {
                        fingerMovedBeyondTapSlop = true
                    }
                }
            }

            PointerPhase.UP -> {
                if (packet.pointerCount == 1 && multiFingerDownMs > 0) {
                    val elapsed = packet.timestampMs - multiFingerDownMs
                    if (!fingerMovedBeyondTapSlop && elapsed <= MULTI_FINGER_TAP_MAX_DURATION_MS) {
                        when (maxFingerCountInGesture) {
                            2 -> actions += PenAction.UndoRequested
                            3 -> actions += PenAction.RedoRequested
                        }
                    }
                    resetMultiFingerState()
                }
            }

            PointerPhase.CANCEL -> resetMultiFingerState()
            else -> Unit
        }
    }

    private fun resetMultiFingerState() {
        multiFingerDownMs = -1L
        maxFingerCountInGesture = 0
        fingerMovedBeyondTapSlop = false
    }

    private fun recordPressureForGameTurboCheck(rawPressure: Float) {
        if (recentStrokePressures.size >= 32) {
            recentStrokePressures.removeFirst()
        }
        recentStrokePressures.addLast(rawPressure)

        if (recentStrokePressures.size >= GAME_TURBO_MIN_SAMPLES) {
            val minP = recentStrokePressures.min()
            val maxP = recentStrokePressures.max()
            // On HyperOS, Game Turbo / touch optimization occasionally clamps stylus pressure to a flat constant (e.g. 1.0f or 0.5f)
            gameTurboDetected = (maxP - minP) <= GAME_TURBO_VARIANCE_EPSILON && maxP > 0.05f
        }
    }

    private fun updateDiagnostics(
        rawPressure: Float,
        mappedPressure: Float,
        tiltDeg: Float,
        rollDeg: Float,
        isHovering: Boolean,
        gestureLabel: String,
        actions: MutableList<PenAction>,
    ) {
        diagnostics = diagnostics.copy(
            rawPressure = rawPressure,
            pressureLevel16384 = quantizePressureLevel(rawPressure),
            mappedPressure = mappedPressure,
            tiltDegrees = tiltDeg,
            barrelRollDegrees = rollDeg,
            isHovering = isHovering,
            lastGestureLabel = gestureLabel,
            gameTurboInterferenceSuspected = gameTurboDetected,
            sampledStrokePoints = recentStrokePressures.size,
        )
        actions += PenAction.DiagnosticsUpdated(diagnostics)
    }
}
