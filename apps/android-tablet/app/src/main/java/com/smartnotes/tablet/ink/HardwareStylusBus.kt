package com.smartnotes.tablet.ink

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/**
 * Uniquely identifies any hardware stylus trigger across Android 14/15 & Xiaomi HyperOS,
 * regardless of whether the stylus emits a KeyCode, ScanCode, ActionButton, ButtonState bit,
 * Scroll axis, or custom AXIS_GENERIC_1..16.
 */
data class StylusEventSignature(
    val kind: String, // KEY, SCAN, ACTION_BTN, BTN_STATE, VSCROLL, HSCROLL, GENERIC_AXIS, ERASER_TIP
    val code: Int,
    val direction: Int = 0, // +1 / -1 for signed axes, 0 otherwise
) {
    fun encode(): String = "$kind:$code:$direction"

    fun displayLabel(): String = when (kind) {
        "KEY" -> "KeyCode $code (${KeyEvent.keyCodeToString(code)})"
        "SCAN" -> "ScanCode $code"
        "ACTION_BTN" -> "ActionBtn $code"
        "BTN_STATE" -> "ButtonState $code"
        "VSCROLL" -> if (direction >= 0) "AXIS_VSCROLL (+)" else "AXIS_VSCROLL (−)"
        "HSCROLL" -> if (direction >= 0) "AXIS_HSCROLL (+)" else "AXIS_HSCROLL (−)"
        "GENERIC_AXIS" -> "AXIS_GENERIC_$code (${if (direction >= 0) "+" else "−"})"
        "ERASER_TIP" -> "TOOL_TYPE_ERASER"
        else -> "$kind:$code"
    }

    companion object {
        fun decode(raw: String?): StylusEventSignature? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(':')
            if (parts.size < 2) return null
            val code = parts[1].toIntOrNull() ?: return null
            val dir = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return StylusEventSignature(parts[0], code, dir)
        }
    }
}

data class DetectedInputDeviceInfo(
    val id: Int,
    val name: String,
    val sourcesLabel: String,
    val isStylus: Boolean,
    val isBluetoothOrHid: Boolean,
)

sealed interface RawStylusEvent {
    val timestampMs: Long
    val formattedLine: String
    val isHoverOnly: Boolean
    val signature: StylusEventSignature?

    data class Key(
        val keyCode: Int,
        val scanCode: Int,
        val action: Int,
        val source: Int,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = false
        override val signature: StylusEventSignature = if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
            StylusEventSignature("KEY", keyCode)
        } else {
            StylusEventSignature("SCAN", scanCode)
        }
        override val formattedLine: String
            get() {
                val act = if (action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"
                val src = HardwareStylusBus.formatSourceShort(source)
                return "[KEY] $act code=$keyCode (${KeyEvent.keyCodeToString(keyCode)}) scan=$scanCode src=$src dev=$deviceName"
            }
    }

    data class MotionButton(
        val actionName: String,
        val actionButton: Int,
        val buttonState: Int,
        val toolType: Int,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = false
        override val signature: StylusEventSignature = if (actionButton != 0) {
            StylusEventSignature("ACTION_BTN", actionButton)
        } else {
            StylusEventSignature("BTN_STATE", buttonState)
        }
        override val formattedLine: String
            get() = "[MOTION] action=$actionName btn=$actionButton state=$buttonState tool=${HardwareStylusBus.formatToolType(toolType)} dev=$deviceName"
    }

    data class AxisScroll(
        val vScroll: Float,
        val hScroll: Float,
        val scroll: Float,
        val toolType: Int,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = false
        override val signature: StylusEventSignature
            get() {
                val v = if (vScroll != 0f) vScroll else scroll
                return if (v != 0f) {
                    StylusEventSignature("VSCROLL", MotionEvent.AXIS_VSCROLL, if (v > 0f) +1 else -1)
                } else {
                    StylusEventSignature("HSCROLL", MotionEvent.AXIS_HSCROLL, if (hScroll > 0f) +1 else -1)
                }
            }
        override val formattedLine: String
            get() = "[AXIS] VSCROLL=${"%+.2f".format(vScroll)} HSCROLL=${"%+.2f".format(hScroll)} SCROLL=${"%+.2f".format(scroll)} tool=${HardwareStylusBus.formatToolType(toolType)}"
    }

    data class GenericAxis(
        val genericNumber: Int, // 1..16
        val value: Float,
        val toolType: Int,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = false
        override val signature: StylusEventSignature =
            StylusEventSignature("GENERIC_AXIS", genericNumber, if (value >= 0f) +1 else -1)
        override val formattedLine: String
            get() = "[AXIS] GENERIC_$genericNumber=${"%+.3f".format(value)} tool=${HardwareStylusBus.formatToolType(toolType)} dev=$deviceName"
    }

    data class TouchButtonTransition(
        val addedButtons: Int,
        val buttonState: Int,
        val toolType: Int,
        val isEraserTip: Boolean,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = false
        override val signature: StylusEventSignature = if (isEraserTip && addedButtons == 0) {
            StylusEventSignature("ERASER_TIP", MotionEvent.TOOL_TYPE_ERASER)
        } else {
            StylusEventSignature("BTN_STATE", addedButtons)
        }
        override val formattedLine: String
            get() = if (isEraserTip && addedButtons == 0) {
                "[TOUCH] TOOL_TYPE_ERASER active dev=$deviceName"
            } else {
                "[TOUCH] btnPressed=$addedButtons state=$buttonState tool=${HardwareStylusBus.formatToolType(toolType)}"
            }
    }

    data class HoverTelemetry(
        val pressure: Float,
        val tiltRad: Float,
        val orientationRad: Float,
        val distance: Float,
        val buttonState: Int,
        val toolType: Int,
        val deviceName: String,
        override val timestampMs: Long,
    ) : RawStylusEvent {
        override val isHoverOnly: Boolean = true
        override val signature: StylusEventSignature? = null
        override val formattedLine: String
            get() = "[HOVER] P=${"%.2f".format(pressure)} tilt=${"%.2f".format(tiltRad)} rot=${"%.2f".format(orientationRad)} dist=${"%.1f".format(distance)} btn=$buttonState"
    }
}

/**
 * Activity-level Singleton Hardware Stylus Bus for Xiaomi Pad 8 Pro + Xiaomi Focus Pen Pro (HyperOS / Android 14+).
 *
 * Captures raw hardware KeyEvents, GenericMotionEvents (buttons, scroll, hover, AXIS_GENERIC_1..16),
 * Touch buttonState transitions, and InputDevice discovery BEFORE Compose focus can consume or drop them.
 */
object HardwareStylusBus {
    const val KEYCODE_STYLUS_BUTTON_PRIMARY = 308
    const val KEYCODE_STYLUS_BUTTON_SECONDARY = 309
    const val KEYCODE_STYLUS_BUTTON_TERTIARY = 310
    const val KEYCODE_STYLUS_BUTTON_TAIL = 311
    private const val KEYCODE_F13_RAW = 183
    private const val KEYCODE_F24_RAW = 194

    private val _events = MutableSharedFlow<RawStylusEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RawStylusEvent> = _events.asSharedFlow()

    private val _recentEvents = MutableStateFlow<List<RawStylusEvent>>(emptyList())
    val recentEvents: StateFlow<List<RawStylusEvent>> = _recentEvents.asStateFlow()

    private val _detectedDevices = MutableStateFlow<List<DetectedInputDeviceInfo>>(emptyList())
    val detectedDevices: StateFlow<List<DetectedInputDeviceInfo>> = _detectedDevices.asStateFlow()

    private val lastGenericAxisValues = FloatArray(16)
    private var lastTouchButtonState: Int = 0
    private var lastEraserTipActive: Boolean = false
    private var lastHoverLogMs: Long = 0L

    private var registeredInputManager: InputManager? = null
    private var registeredListener: InputManager.InputDeviceListener? = null

    fun startMonitoringInputDevices(context: Context) {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        refreshDetectedDevices(im)
        if (registeredListener != null) return
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refreshDetectedDevices(im)
            override fun onInputDeviceRemoved(deviceId: Int) = refreshDetectedDevices(im)
            override fun onInputDeviceChanged(deviceId: Int) = refreshDetectedDevices(im)
        }
        im.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        registeredInputManager = im
        registeredListener = listener
    }

    fun stopMonitoringInputDevices() {
        val listener = registeredListener ?: return
        registeredInputManager?.unregisterInputDeviceListener(listener)
        registeredListener = null
        registeredInputManager = null
    }

    fun refreshDetectedDevices(context: Context) {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        refreshDetectedDevices(im)
    }

    private fun refreshDetectedDevices(im: InputManager) {
        val list = mutableListOf<DetectedInputDeviceInfo>()
        for (id in im.inputDeviceIds) {
            val dev = im.getInputDevice(id) ?: continue
            val src = dev.sources
            val isStylus = (src and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
                (src and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS ||
                dev.name.contains("pen", ignoreCase = true) ||
                dev.name.contains("stylus", ignoreCase = true)
            val isBtOrHid = !dev.isVirtual && (
                (src and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS ||
                    (src and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD ||
                    (src and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                    dev.isExternal
                )
            if (isStylus || isBtOrHid) {
                list += DetectedInputDeviceInfo(
                    id = id,
                    name = dev.name ?: "Device #$id",
                    sourcesLabel = formatSourcesList(src),
                    isStylus = isStylus,
                    isBluetoothOrHid = isBtOrHid,
                )
            }
        }
        _detectedDevices.value = list.sortedWith(compareByDescending<DetectedInputDeviceInfo> { it.isStylus }.thenBy { it.name })
    }

    fun emit(event: RawStylusEvent) {
        _events.tryEmit(event)
        _recentEvents.update { prev -> (listOf(event) + prev).take(15) }
    }

    fun clearRecentEvents() {
        _recentEvents.value = emptyList()
    }

    /**
     * Inspects Activity.dispatchKeyEvent before Compose sees it.
     * Emits stylus keys, function keys F13..F24, PAGE_UP/DOWN, VOLUME_UP/DOWN, or unknown keys from non-keyboard devices.
     */
    fun inspectKeyEvent(event: KeyEvent): RawStylusEvent.Key? {
        val code = event.keyCode
        val isStylusKey = code in KEYCODE_STYLUS_BUTTON_PRIMARY..KEYCODE_STYLUS_BUTTON_TAIL ||
            code in KEYCODE_F13_RAW..KEYCODE_F24_RAW ||
            code == KeyEvent.KEYCODE_PAGE_UP ||
            code == KeyEvent.KEYCODE_PAGE_DOWN ||
            code == KeyEvent.KEYCODE_VOLUME_UP ||
            code == KeyEvent.KEYCODE_VOLUME_DOWN ||
            code == 314 || code == 315 ||
            (event.source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
            (event.source and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS ||
            (code == KeyEvent.KEYCODE_UNKNOWN && event.scanCode != 0) ||
            (!FocusPenGestureManager.isStandardKeyboardOrNavigationKey(code) &&
                (event.device?.name?.contains("pen", ignoreCase = true) == true ||
                    event.device?.name?.contains("stylus", ignoreCase = true) == true ||
                    code >= 260))

        if (!isStylusKey) return null
        val raw = RawStylusEvent.Key(
            keyCode = code,
            scanCode = event.scanCode,
            action = event.action,
            source = event.source,
            deviceName = event.device?.name ?: "unknown",
            timestampMs = event.eventTime,
        )
        emit(raw)
        return raw
    }

    /**
     * Inspects Activity.dispatchGenericMotionEvent BEFORE Compose/View hierarchy can consume it.
     * Emits ACTION_BUTTON_PRESS, ACTION_BUTTON_RELEASE, ACTION_SCROLL, throttled ACTION_HOVER_MOVE,
     * plus scans ALL AXIS_GENERIC_1..AXIS_GENERIC_16 (axis codes 32..47) for non-zero deltas!
     */
    fun inspectGenericMotionEvent(event: MotionEvent): List<RawStylusEvent> {
        val out = mutableListOf<RawStylusEvent>()
        val devName = event.device?.name ?: "stylus"
        val toolType = if (event.pointerCount > 0) event.getToolType(0) else MotionEvent.TOOL_TYPE_UNKNOWN

        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val ev = RawStylusEvent.MotionButton(
                    actionName = "BUTTON_PRESS",
                    actionButton = event.actionButton,
                    buttonState = event.buttonState,
                    toolType = toolType,
                    deviceName = devName,
                    timestampMs = event.eventTime,
                )
                emit(ev); out += ev
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val ev = RawStylusEvent.MotionButton(
                    actionName = "BUTTON_RELEASE",
                    actionButton = event.actionButton,
                    buttonState = event.buttonState,
                    toolType = toolType,
                    deviceName = devName,
                    timestampMs = event.eventTime,
                )
                emit(ev); out += ev
            }
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                val scroll = event.getAxisValue(MotionEvent.AXIS_SCROLL)
                if (vScroll != 0f || hScroll != 0f || scroll != 0f) {
                    val ev = RawStylusEvent.AxisScroll(
                        vScroll = vScroll,
                        hScroll = hScroll,
                        scroll = scroll,
                        toolType = toolType,
                        deviceName = devName,
                        timestampMs = event.eventTime,
                    )
                    emit(ev); out += ev
                }
            }
            MotionEvent.ACTION_HOVER_MOVE -> {
                // Check for button press transitions during hover as well
                val newlyPressed = event.buttonState and lastTouchButtonState.inv()
                if (newlyPressed != 0) {
                    val btnEv = RawStylusEvent.MotionButton(
                        actionName = "HOVER_BTN_PRESS",
                        actionButton = newlyPressed,
                        buttonState = event.buttonState,
                        toolType = toolType,
                        deviceName = devName,
                        timestampMs = event.eventTime,
                    )
                    emit(btnEv); out += btnEv
                }
                lastTouchButtonState = event.buttonState

                val now = event.eventTime
                if (now - lastHoverLogMs >= 260L &&
                    (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER)
                ) {
                    lastHoverLogMs = now
                    val hEv = RawStylusEvent.HoverTelemetry(
                        pressure = event.getAxisValue(MotionEvent.AXIS_PRESSURE),
                        tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT),
                        orientationRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION),
                        distance = event.getAxisValue(MotionEvent.AXIS_DISTANCE),
                        buttonState = event.buttonState,
                        toolType = toolType,
                        deviceName = devName,
                        timestampMs = now,
                    )
                    emit(hEv); out += hEv
                }
            }
        }

        // Scan ALL AXIS_GENERIC_1..AXIS_GENERIC_16 (MotionEvent.AXIS_GENERIC_1 = 32 .. AXIS_GENERIC_16 = 47)
        for (i in 0 until 16) {
            val axisCode = MotionEvent.AXIS_GENERIC_1 + i
            val v = event.getAxisValue(axisCode)
            if (abs(v) > 0.01f && abs(v - lastGenericAxisValues[i]) > 0.02f) {
                val gEv = RawStylusEvent.GenericAxis(
                    genericNumber = i + 1,
                    value = v,
                    toolType = toolType,
                    deviceName = devName,
                    timestampMs = event.eventTime,
                )
                emit(gEv); out += gEv
            }
            lastGenericAxisValues[i] = v
        }

        return out
    }

    /**
     * Inspects Activity.dispatchTouchEvent to detect stylus buttonState transitions
     * (BUTTON_STYLUS_PRIMARY, SECONDARY, TERTIARY, BACK, FORWARD) and TOOL_TYPE_ERASER during contact.
     */
    fun inspectTouchEvent(event: MotionEvent): List<RawStylusEvent> {
        val out = mutableListOf<RawStylusEvent>()
        val devName = event.device?.name ?: "touch"
        val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
        val toolType = if (event.pointerCount > 0) event.getToolType(idx) else MotionEvent.TOOL_TYPE_UNKNOWN

        val interestingMask = MotionEvent.BUTTON_STYLUS_PRIMARY or
            MotionEvent.BUTTON_STYLUS_SECONDARY or
            MotionEvent.BUTTON_TERTIARY or
            MotionEvent.BUTTON_BACK or
            MotionEvent.BUTTON_FORWARD

        val currentButtons = event.buttonState and interestingMask
        val newlyPressed = currentButtons and lastTouchButtonState.inv()
        lastTouchButtonState = currentButtons

        if (newlyPressed != 0) {
            val ev = RawStylusEvent.TouchButtonTransition(
                addedButtons = newlyPressed,
                buttonState = event.buttonState,
                toolType = toolType,
                isEraserTip = toolType == MotionEvent.TOOL_TYPE_ERASER,
                deviceName = devName,
                timestampMs = event.eventTime,
            )
            emit(ev); out += ev
        }

        val isEraserNow = toolType == MotionEvent.TOOL_TYPE_ERASER && event.actionMasked == MotionEvent.ACTION_DOWN
        if (isEraserNow && !lastEraserTipActive) {
            val ev = RawStylusEvent.TouchButtonTransition(
                addedButtons = 0,
                buttonState = event.buttonState,
                toolType = toolType,
                isEraserTip = true,
                deviceName = devName,
                timestampMs = event.eventTime,
            )
            emit(ev); out += ev
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            lastEraserTipActive = false
        } else if (isEraserNow) {
            lastEraserTipActive = true
        }

        return out
    }

    fun formatSourceShort(source: Int): String = when {
        (source and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS -> "BT_STYLUS"
        (source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS -> "STYLUS"
        (source and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD -> "KEYBOARD"
        (source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE -> "MOUSE"
        else -> "0x${source.toString(16)}"
    }

    fun formatSourcesList(source: Int): String {
        val tags = mutableListOf<String>()
        if ((source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS) tags += "STYLUS"
        if ((source and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS) tags += "BT_STYLUS"
        if ((source and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) tags += "TOUCH"
        if ((source and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD) tags += "KEYBOARD"
        if ((source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE) tags += "MOUSE"
        if (tags.isEmpty()) tags += "HID(0x${source.toString(16)})"
        return tags.joinToString(" · ")
    }

    fun formatToolType(toolType: Int): String = when (toolType) {
        MotionEvent.TOOL_TYPE_STYLUS -> "STYLUS"
        MotionEvent.TOOL_TYPE_ERASER -> "ERASER"
        MotionEvent.TOOL_TYPE_FINGER -> "FINGER"
        MotionEvent.TOOL_TYPE_MOUSE -> "MOUSE"
        else -> "UNK($toolType)"
    }
}
