package com.smartnotes.tablet.ink

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class FocusPenGestureSlot(val labelRo: String) {
    DOUBLE_TAP("Double-Tap"),
    SWIPE_UP("Swipe Sus (Corpul pixului)"),
    SWIPE_DOWN("Swipe Jos (Corpul pixului)"),
    PINCH("Gentle Pinch / Squeeze"),
    FOCUS_BUTTON("Buton Focus / Secundar"),
}

enum class FocusPenMappedAction(val labelRo: String) {
    TOGGLE_ERASER("Gumă"),
    TOGGLE_LASSO("Lasso"),
    UNDO("Undo"),
    RADIAL_MENU("Meniu Radial"),
    BRUSH_SIZE_UP("Brush Size +"),
    BRUSH_SIZE_DOWN("Brush Size −"),
    OPACITY_UP("Opacitate +"),
    OPACITY_DOWN("Opacitate −"),
    ZOOM_IN("Zoom +"),
    ZOOM_OUT("Zoom −"),
    EYEDROPPER("Eyedropper"),
    COLOR_PICKER("Color Picker"),
}

data class SlotBinding(
    val signature: StylusEventSignature,
    val action: FocusPenMappedAction,
)

data class FocusPenGestureBindings(
    val slots: Map<FocusPenGestureSlot, SlotBinding> = defaultSlots(),
) {
    fun bindingFor(slot: FocusPenGestureSlot): SlotBinding =
        slots[slot] ?: defaultSlots().getValue(slot)

    companion object {
        /**
         * Smart out-of-the-box Android 14/15 & Xiaomi Focus Pen Pro defaults:
         * - PRIMARY (308 / BUTTON_STYLUS_PRIMARY) -> Toggle Eraser
         * - SECONDARY (309 / BUTTON_STYLUS_SECONDARY) -> Radial Menu
         * - VSCROLL (+) / PAGE_UP -> Brush Size +
         * - VSCROLL (−) / PAGE_DOWN -> Brush Size −
         */
        fun defaultSlots(): Map<FocusPenGestureSlot, SlotBinding> = mapOf(
            FocusPenGestureSlot.DOUBLE_TAP to SlotBinding(
                signature = StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_PRIMARY),
                action = FocusPenMappedAction.TOGGLE_ERASER,
            ),
            FocusPenGestureSlot.SWIPE_UP to SlotBinding(
                signature = StylusEventSignature("VSCROLL", MotionEvent.AXIS_VSCROLL, +1),
                action = FocusPenMappedAction.BRUSH_SIZE_UP,
            ),
            FocusPenGestureSlot.SWIPE_DOWN to SlotBinding(
                signature = StylusEventSignature("VSCROLL", MotionEvent.AXIS_VSCROLL, -1),
                action = FocusPenMappedAction.BRUSH_SIZE_DOWN,
            ),
            FocusPenGestureSlot.PINCH to SlotBinding(
                signature = StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_SECONDARY),
                action = FocusPenMappedAction.RADIAL_MENU,
            ),
            FocusPenGestureSlot.FOCUS_BUTTON to SlotBinding(
                signature = StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_TERTIARY),
                action = FocusPenMappedAction.UNDO,
            ),
        )
    }
}

data class FocusPenRecorderState(
    val recordingSlot: FocusPenGestureSlot? = null,
    val recordingRemainingSec: Int = 0,
    val bindings: FocusPenGestureBindings = FocusPenGestureBindings(),
    val statusHint: String? = null,
)

sealed interface FocusPenHardwareCommand {
    data class ExecuteMappedAction(val action: FocusPenMappedAction) : FocusPenHardwareCommand
}

/**
 * Activity-level Xiaomi Focus Pen Pro Hardware Gesture Manager & 5-Second Real Event Recorder.
 *
 * Consumes events from [HardwareStylusBus] (KeyCode, ScanCode, ActionButton, ButtonState,
 * AXIS_VSCROLL/HSCROLL, AXIS_GENERIC_1..16), persists all slot bindings & actions in SharedPreferences,
 * and provides smart Android 14/15 out-of-the-box mappings.
 */
class FocusPenGestureManager(context: Context) {

    private val prefs = context.getSharedPreferences("focus_pen_gestures_v2", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var countdownRunnable: Runnable? = null

    private val _state = MutableStateFlow(
        FocusPenRecorderState(bindings = loadBindings()),
    )
    val state: StateFlow<FocusPenRecorderState> = _state.asStateFlow()

    fun startRecording(slot: FocusPenGestureSlot) {
        cancelCountdown()
        _state.update {
            it.copy(
                recordingSlot = slot,
                recordingRemainingSec = 5,
                statusHint = "🎙 Listening (5s) pentru „${slot.labelRo}” — apasă butonul sau fă gestul pe pix...",
            )
        }
        scheduleCountdownTick(remainingSec = 5)
    }

    fun cancelRecording(reason: String? = null) {
        cancelCountdown()
        _state.update {
            it.copy(
                recordingSlot = null,
                recordingRemainingSec = 0,
                statusHint = reason,
            )
        }
    }

    fun setSlotAction(slot: FocusPenGestureSlot, action: FocusPenMappedAction) {
        val current = _state.value.bindings
        val updatedSlot = current.bindingFor(slot).copy(action = action)
        prefs.edit().putString("act_${slot.name}", action.name).apply()
        _state.update {
            it.copy(
                bindings = current.copy(slots = current.slots + (slot to updatedSlot)),
            )
        }
    }

    fun resetDefaults() {
        prefs.edit().clear().apply()
        _state.update {
            it.copy(
                recordingSlot = null,
                recordingRemainingSec = 0,
                bindings = FocusPenGestureBindings(),
                statusHint = "✓ Mapări implicite Android 14/15 restaurate.",
            )
        }
    }

    /**
     * Processes a captured [RawStylusEvent] from [HardwareStylusBus]:
     * - If currently recording a gesture slot: binds the FIRST non-hover event signature and saves it!
     * - Otherwise: resolves the mapped [FocusPenHardwareCommand] (recorded binding OR smart Android 14/15 default).
     */
    fun processRawEvent(
        rawEvent: RawStylusEvent,
        isTextInputFocused: Boolean = false,
        isEditorActive: Boolean = true,
    ): FocusPenHardwareCommand? {
        if (rawEvent.isHoverOnly) return null
        if (rawEvent is RawStylusEvent.Key && rawEvent.action != KeyEvent.ACTION_DOWN) return null
        if (rawEvent is RawStylusEvent.MotionButton && rawEvent.actionName == "BUTTON_RELEASE") return null

        val sig = rawEvent.signature ?: return null

        // 1. Recording mode captures ANY non-hover hardware event (KeyCode, ScanCode, ActionButton, ButtonState, Scroll, GenericAxis)
        val recSlot = _state.value.recordingSlot
        if (recSlot != null) {
            saveRecordedSignature(recSlot, sig)
            return null
        }

        // 2. Normal execution mode (only in Editor and NEVER while a TextField has focus)
        if (!isEditorActive || isTextInputFocused) return null
        if (rawEvent is RawStylusEvent.AxisScroll && rawEvent.toolType == MotionEvent.TOOL_TYPE_MOUSE) return null

        // Match against user-recorded or default slot signatures first
        val bindings = _state.value.bindings
        for (slot in FocusPenGestureSlot.entries) {
            val sb = bindings.bindingFor(slot)
            if (sb.signature == sig) {
                return FocusPenHardwareCommand.ExecuteMappedAction(sb.action)
            }
        }

        // Out-of-the-box Android 14/15 & Xiaomi fallback matches (buttonState, actionButton, PageUp/Down, stylus keys)
        val fallbackAction: FocusPenMappedAction? = when {
            sig == StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_PRIMARY) ||
                sig == StylusEventSignature("ACTION_BTN", MotionEvent.BUTTON_STYLUS_PRIMARY) ||
                sig == StylusEventSignature("BTN_STATE", MotionEvent.BUTTON_STYLUS_PRIMARY) ->
                bindings.bindingFor(FocusPenGestureSlot.DOUBLE_TAP).action

            sig == StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_SECONDARY) ||
                sig == StylusEventSignature("KEY", 314) ||
                sig == StylusEventSignature("ACTION_BTN", MotionEvent.BUTTON_STYLUS_SECONDARY) ||
                sig == StylusEventSignature("BTN_STATE", MotionEvent.BUTTON_STYLUS_SECONDARY) ->
                bindings.bindingFor(FocusPenGestureSlot.PINCH).action

            sig == StylusEventSignature("KEY", KeyEvent.KEYCODE_PAGE_UP) ||
                (sig.kind == "VSCROLL" && sig.direction > 0) ->
                bindings.bindingFor(FocusPenGestureSlot.SWIPE_UP).action

            sig == StylusEventSignature("KEY", KeyEvent.KEYCODE_PAGE_DOWN) ||
                (sig.kind == "VSCROLL" && sig.direction < 0) ->
                bindings.bindingFor(FocusPenGestureSlot.SWIPE_DOWN).action

            sig == StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_TERTIARY) ||
                sig == StylusEventSignature("KEY", HardwareStylusBus.KEYCODE_STYLUS_BUTTON_TAIL) ||
                sig == StylusEventSignature("ACTION_BTN", MotionEvent.BUTTON_TERTIARY) ->
                bindings.bindingFor(FocusPenGestureSlot.FOCUS_BUTTON).action

            else -> null
        }

        return fallbackAction?.let { FocusPenHardwareCommand.ExecuteMappedAction(it) }
    }

    private fun saveRecordedSignature(slot: FocusPenGestureSlot, sig: StylusEventSignature) {
        cancelCountdown()
        val current = _state.value.bindings
        val updatedSlot = current.bindingFor(slot).copy(signature = sig)
        prefs.edit().putString("sig_${slot.name}", sig.encode()).apply()
        _state.update {
            it.copy(
                recordingSlot = null,
                recordingRemainingSec = 0,
                bindings = current.copy(slots = current.slots + (slot to updatedSlot)),
                statusHint = "✓ Salvat ${slot.labelRo} → ${sig.displayLabel()}",
            )
        }
    }

    private fun scheduleCountdownTick(remainingSec: Int) {
        val r = Runnable {
            val next = remainingSec - 1
            if (next <= 0) {
                cancelRecording("⏱ Timp expirat (5s). Dacă gestul a declanșat o acțiune HyperOS, dezactivează scurtătura din Setări Tabletă.")
            } else {
                _state.update {
                    it.copy(
                        recordingRemainingSec = next,
                        statusHint = "🎙 Listening (${next}s) pentru „${it.recordingSlot?.labelRo ?: ""}”...",
                    )
                }
                scheduleCountdownTick(next)
            }
        }
        countdownRunnable = r
        mainHandler.postDelayed(r, 1000L)
    }

    private fun cancelCountdown() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
    }

    private fun loadBindings(): FocusPenGestureBindings {
        val defaults = FocusPenGestureBindings.defaultSlots()
        val loaded = LinkedHashMap<FocusPenGestureSlot, SlotBinding>()
        for (slot in FocusPenGestureSlot.entries) {
            val def = defaults.getValue(slot)
            val sig = StylusEventSignature.decode(prefs.getString("sig_${slot.name}", null)) ?: def.signature
            val act = runCatching {
                FocusPenMappedAction.valueOf(prefs.getString("act_${slot.name}", def.action.name)!!)
            }.getOrDefault(def.action)
            loaded[slot] = SlotBinding(sig, act)
        }
        return FocusPenGestureBindings(loaded)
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
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_MENU -> true
            else -> keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
                keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
                keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9
        }
    }
}
