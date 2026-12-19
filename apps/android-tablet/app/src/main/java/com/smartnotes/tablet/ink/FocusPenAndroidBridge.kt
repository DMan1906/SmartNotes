package com.smartnotes.tablet.ink

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor
import com.smartnotes.engine.stylus.FocusPenInputController
import com.smartnotes.engine.stylus.HapticCue
import com.smartnotes.engine.stylus.PenAction
import com.smartnotes.engine.stylus.PointerKind
import com.smartnotes.engine.stylus.PointerPhase
import com.smartnotes.engine.stylus.RawPenPacket

/**
 * Native Android bridge connecting Xiaomi Pad 8 Pro + Xiaomi Focus Pen Pro hardware MotionEvents,
 * Hover events, MotionEventPredictor (120Hz low-latency prediction), KeyEvents, and Haptics
 * directly to [FocusPenInputController].
 */
class FocusPenAndroidBridge(
    private val hostView: View,
    val controller: FocusPenInputController,
) {
    private val predictor: MotionEventPredictor = MotionEventPredictor.newInstance(hostView)

    fun onTouchEvent(event: MotionEvent): List<PenAction> {
        predictor.record(event)
        val predicted = predictor.predict()

        val idx = event.actionIndex
        val toolType = event.getToolType(idx)
        val kind = mapToolType(toolType)
        val isCanceledFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0
        val phase = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (isCanceledFlag) PointerPhase.CANCEL else PointerPhase.DOWN
            MotionEvent.ACTION_MOVE -> PointerPhase.MOVE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                if (isCanceledFlag) PointerPhase.CANCEL else PointerPhase.UP
            MotionEvent.ACTION_CANCEL -> PointerPhase.CANCEL
            else -> return emptyList()
        }

        // Dispatch ALL historical 120Hz/240Hz batched samples first (stylus, eraser, or finger) for silky continuous curves
        val emitted = mutableListOf<PenAction>()
        if (phase == PointerPhase.MOVE && event.historySize > 0) {
            for (h in 0 until event.historySize) {
                emitted += controller.processPointer(
                    RawPenPacket(
                        pointerId = event.getPointerId(idx),
                        pointerKind = kind,
                        phase = PointerPhase.MOVE,
                        x = event.getHistoricalX(idx, h),
                        y = event.getHistoricalY(idx, h),
                        rawPressure = event.getHistoricalPressure(idx, h),
                        tiltRadians = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, idx, h),
                        orientationRadians = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, idx, h),
                        timestampMs = event.getHistoricalEventTime(h),
                        pointerCount = event.pointerCount,
                        primaryStylusButtonPressed = (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0,
                        secondaryStylusButtonPressed = (event.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0,
                        touchMajorPx = event.getHistoricalTouchMajor(idx, h),
                    ),
                )
            }
        }

        val predictedX = if (predicted != null && predicted.pointerCount > 0) predicted.x else null
        val predictedY = if (predicted != null && predicted.pointerCount > 0) predicted.y else null

        emitted += controller.processPointer(
            RawPenPacket(
                pointerId = event.getPointerId(idx),
                pointerKind = kind,
                phase = phase,
                x = event.getX(idx),
                y = event.getY(idx),
                rawPressure = event.getPressure(idx),
                tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, idx),
                orientationRadians = event.getOrientation(idx),
                timestampMs = event.eventTime,
                pointerCount = event.pointerCount,
                primaryStylusButtonPressed = (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0,
                secondaryStylusButtonPressed = (event.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0,
                touchMajorPx = event.getTouchMajor(idx),
                predictedX = predictedX,
                predictedY = predictedY,
            ),
        )

        dispatchHapticsIfNeeded(emitted)
        return emitted
    }

    fun onHoverEvent(event: MotionEvent): List<PenAction> {
        val idx = event.actionIndex
        val phase = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> PointerPhase.HOVER_ENTER
            MotionEvent.ACTION_HOVER_MOVE -> PointerPhase.HOVER_MOVE
            MotionEvent.ACTION_HOVER_EXIT -> PointerPhase.HOVER_EXIT
            else -> return emptyList()
        }
        return controller.processPointer(
            RawPenPacket(
                pointerId = event.getPointerId(idx),
                pointerKind = mapToolType(event.getToolType(idx)),
                phase = phase,
                x = event.getX(idx),
                y = event.getY(idx),
                rawPressure = event.getPressure(idx),
                tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, idx),
                orientationRadians = event.getOrientation(idx),
                timestampMs = event.eventTime,
            ),
        )
    }

    fun onGenericMotionEvent(event: MotionEvent): List<PenAction> {
        // Focus Pen Pro barrel slide up/down reports vertical scroll deltas on HyperOS
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vScroll != 0f) {
                return controller.onBarrelSlide(vScroll)
            }
        }
        return emptyList()
    }

    fun onKeyDown(keyCode: Int, event: KeyEvent): List<PenAction> {
        val actions = controller.onHardwareKeyEvent(keyCode, event.eventTime)
        dispatchHapticsIfNeeded(actions)
        return actions
    }

    fun triggerHaptic(cue: HapticCue) {
        when (cue) {
            HapticCue.ANGLE_SNAP, HapticCue.RADIAL_MENU_SELECT -> {
                hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            HapticCue.SHAPE_SNAP, HapticCue.PINCH_OPEN_RADIAL -> {
                vibrateCustom(durationMs = 14L, amplitude = 110)
            }
            HapticCue.TOOL_TOGGLE -> {
                hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
    }

    private fun dispatchHapticsIfNeeded(actions: List<PenAction>) {
        for (action in actions) {
            if (action is PenAction.TriggerHaptic) {
                triggerHaptic(action.cue)
            }
        }
    }

    private fun vibrateCustom(durationMs: Long, amplitude: Int) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = hostView.context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            hostView.context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
        }
    }

    private fun mapToolType(toolType: Int): PointerKind = when (toolType) {
        MotionEvent.TOOL_TYPE_STYLUS -> PointerKind.STYLUS
        MotionEvent.TOOL_TYPE_ERASER -> PointerKind.STYLUS_ERASER
        MotionEvent.TOOL_TYPE_FINGER -> PointerKind.FINGER
        MotionEvent.TOOL_TYPE_MOUSE -> PointerKind.MOUSE
        else -> PointerKind.PALM
    }
}
