package com.smartnotes.tablet.ink

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class FocusPenGestureSlot(val labelRo: String) {
    DOUBLE_TAP("Double-Tap / Buton"),
    SWIPE_UP("Swipe Sus (Corpul pixului)"),
    SWIPE_DOWN("Swipe Jos (Corpul pixului)"),
    PINCH("Gentle Pinch / Strângere"),
}

enum class FocusPenMappedAction(val labelRo: String) {
    TOGGLE_ERASER("Comută Gumă"),
    TOGGLE_LASSO("Comută Lasso"),
    UNDO("Undo"),
    COLOR_PICKER("Color Picker"),
    RADIAL_MENU("Meniu Radial"),
}

data class FocusPenGestureBindings(
    val doubleTapKeyCode: Int = 311, // KEYCODE_STYLUS_BUTTON_PRIMARY
    val swipeUpKeyCode: Int = KeyEvent.KEYCODE_PAGE_UP,
    val swipeDownKeyCode: Int = KeyEvent.KEYCODE_PAGE_DOWN,
    val pinchKeyCode: Int = 314, // HyperOS Focus Pen Pro Pinch / Secondary
    val doubleTapAction: FocusPenMappedAction = FocusPenMappedAction.TOGGLE_ERASER,
)

data class FocusPenRecorderState(
    val recordingSlot: FocusPenGestureSlot? = null,
    val bindings: FocusPenGestureBindings = FocusPenGestureBindings(),
    val rawEventLog: List<String> = emptyList(),
)

sealed interface FocusPenHardwareCommand {
    data class ExecuteMappedAction(val action: FocusPenMappedAction) : FocusPenHardwareCommand
    data class BarrelSwipe(val direction: Int) : FocusPenHardwareCommand // +1 up, -1 down
    data object OpenRadialMenu : FocusPenHardwareCommand
}

/**
 * Activity-level Xiaomi Focus Pen Pro Hardware Gesture Manager & Interactive Gesture Recorder ("Detectează gest").
 *
 * Intercepts KeyEvents (dispatchKeyEvent) and GenericMotionEvents (AXIS_VSCROLL / AXIS_SCROLL)
 * directly from HyperOS on Xiaomi Pad 8 Pro, supports user-recorded vendor keycodes persisted in
 * SharedPreferences, and feeds live raw event telemetry into Settings.
 */
class FocusPenGestureManager(context: Context) {

    private val prefs = context.getSharedPreferences("focus_pen_gestures_v1", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        FocusPenRecorderState(bindings = loadBindings()),
    )
    val state: StateFlow<FocusPenRecorderState> = _state.asStateFlow()

    fun startRecording(slot: FocusPenGestureSlot) {
        _state.update { it.copy(recordingSlot = slot) }
        appendLog("🎙 Aștept gest fizic pentru: ${slot.labelRo}...")
    }

    fun cancelRecording() {
        _state.update { it.copy(recordingSlot = null) }
    }

    fun setDoubleTapAction(action: FocusPenMappedAction) {
        prefs.edit().putString("action_double_tap", action.name).apply()
        _state.update { it.copy(bindings = it.bindings.copy(doubleTapAction = action)) }
    }

    companion object {
        /**
         * Returns true for all standard typing, deletion, IME, navigation, modifier, and system keys
         * so stylus hardware interception NEVER swallows Backspace, Delete, Enter, arrows, or text input.
         */
        fun isStandardKeyboardOrNavigationKey(keyCode: Int): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_FORWARD_DEL,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_INSERT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_SHIFT_RIGHT,
            KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT,
            KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.KEYCODE_ALT_RIGHT,
            KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.KEYCODE_META_RIGHT,
            KeyEvent.KEYCODE_CAPS_LOCK,
            KeyEvent.KEYCODE_NUM_LOCK,
            KeyEvent.KEYCODE_SYM,
            KeyEvent.KEYCODE_FUNCTION,
            KeyEvent.KEYCODE_LANGUAGE_SWITCH,
            KeyEvent.KEYCODE_COMMA,
            KeyEvent.KEYCODE_PERIOD,
            KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_LEFT_BRACKET,
            KeyEvent.KEYCODE_RIGHT_BRACKET,
            KeyEvent.KEYCODE_BACKSLASH,
            KeyEvent.KEYCODE_SEMICOLON,
            KeyEvent.KEYCODE_APOSTROPHE,
            KeyEvent.KEYCODE_SLASH,
            KeyEvent.KEYCODE_GRAVE,
            KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_STAR,
            KeyEvent.KEYCODE_POUND,
            KeyEvent.KEYCODE_AT,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_MENU -> true
            else -> keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
                keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
                keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9
        }
    }

    fun handleActivityKeyEvent(event: KeyEvent, isTextInputFocused: Boolean = false): FocusPenHardwareCommand? {
        if (isTextInputFocused) return null
        val code = event.keyCode
        if (isStandardKeyboardOrNavigationKey(code)) return null
        if (event.action != KeyEvent.ACTION_DOWN) return null

        val keyName = KeyEvent.keyCodeToString(code)
        val recSlot = _state.value.recordingSlot
        if (recSlot != null) {
            appendLog("KeyEvent DOWN: code=$code ($keyName) src=${event.source}")
            saveRecordedKeyCode(recSlot, code)
            appendLog("✓ Salvat ${recSlot.labelRo} → KeyCode $code ($keyName)")
            return null
        }

        val b = _state.value.bindings
        val command = when (code) {
            b.doubleTapKeyCode, KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY ->
                FocusPenHardwareCommand.ExecuteMappedAction(b.doubleTapAction)
            b.swipeUpKeyCode, KeyEvent.KEYCODE_PAGE_UP ->
                FocusPenHardwareCommand.BarrelSwipe(+1)
            b.swipeDownKeyCode, KeyEvent.KEYCODE_PAGE_DOWN ->
                FocusPenHardwareCommand.BarrelSwipe(-1)
            b.pinchKeyCode, KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ->
                FocusPenHardwareCommand.OpenRadialMenu
            else -> null
        }
        if (command != null) {
            appendLog("KeyEvent DOWN: code=$code ($keyName) src=${event.source}")
        }
        return command
    }

    fun handleGenericMotionEvent(event: MotionEvent): FocusPenHardwareCommand? {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL) return null
        val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val scroll = event.getAxisValue(MotionEvent.AXIS_SCROLL)
        val delta = if (vScroll != 0f) vScroll else scroll
        if (delta == 0f) return null

        val toolType = event.getToolType(0)
        appendLog("MotionScroll: vScroll=${"%.2f".format(vScroll)} scroll=${"%.2f".format(scroll)} tool=$toolType")

        // Ignore mouse scroll (handled by canvas zoom); treat stylus/unknown scroll as barrel swipe!
        if (toolType == MotionEvent.TOOL_TYPE_MOUSE) return null

        val recSlot = _state.value.recordingSlot
        if (recSlot == FocusPenGestureSlot.SWIPE_UP || recSlot == FocusPenGestureSlot.SWIPE_DOWN) {
            _state.update { it.copy(recordingSlot = null) }
            appendLog("✓ Detectat AXIS_VSCROLL (${if (delta > 0) "Sus" else "Jos"}) activ automat!")
            return null
        }
        return FocusPenHardwareCommand.BarrelSwipe(if (delta > 0f) +1 else -1)
    }

    fun logStylusTelemetry(pressure: Float, tiltDeg: Float, rollDeg: Float, buttonState: Int) {
        if (_state.value.recordingSlot != null && buttonState != 0) {
            appendLog("Stylus btn=$buttonState P=${"%.3f".format(pressure)} T=${"%.1f".format(tiltDeg)}° R=${"%.1f".format(rollDeg)}°")
        }
    }

    private fun saveRecordedKeyCode(slot: FocusPenGestureSlot, keyCode: Int) {
        val current = _state.value.bindings
        val updated = when (slot) {
            FocusPenGestureSlot.DOUBLE_TAP -> {
                prefs.edit().putInt("kc_double_tap", keyCode).apply()
                current.copy(doubleTapKeyCode = keyCode)
            }
            FocusPenGestureSlot.SWIPE_UP -> {
                prefs.edit().putInt("kc_swipe_up", keyCode).apply()
                current.copy(swipeUpKeyCode = keyCode)
            }
            FocusPenGestureSlot.SWIPE_DOWN -> {
                prefs.edit().putInt("kc_swipe_down", keyCode).apply()
                current.copy(swipeDownKeyCode = keyCode)
            }
            FocusPenGestureSlot.PINCH -> {
                prefs.edit().putInt("kc_pinch", keyCode).apply()
                current.copy(pinchKeyCode = keyCode)
            }
        }
        _state.update { it.copy(recordingSlot = null, bindings = updated) }
    }

    private fun loadBindings(): FocusPenGestureBindings = FocusPenGestureBindings(
        doubleTapKeyCode = prefs.getInt("kc_double_tap", 311),
        swipeUpKeyCode = prefs.getInt("kc_swipe_up", KeyEvent.KEYCODE_PAGE_UP),
        swipeDownKeyCode = prefs.getInt("kc_swipe_down", KeyEvent.KEYCODE_PAGE_DOWN),
        pinchKeyCode = prefs.getInt("kc_pinch", 314),
        doubleTapAction = runCatching {
            FocusPenMappedAction.valueOf(prefs.getString("action_double_tap", FocusPenMappedAction.TOGGLE_ERASER.name)!!)
        }.getOrDefault(FocusPenMappedAction.TOGGLE_ERASER),
    )

    private fun appendLog(entry: String) {
        _state.update { st ->
            st.copy(rawEventLog = (listOf(entry) + st.rawEventLog).take(14))
        }
    }
}
