package com.smartnotes.engine.stylus

import kotlin.math.hypot

/**
 * Raw touch sample passed into the 4-layer [InputRejectionFilter] before entering the ink pipeline.
 */
data class FilterTouchSample(
    val pointerId: Int,
    val pointerKind: PointerKind,
    val phase: PointerPhase,
    val screenX: Float,
    val screenY: Float,
    val rawPressure: Float,
    val mappedPressure: Float,
    val tiltRadians: Float,
    val orientationRadians: Float,
    val timestampMs: Long,
    val pointerCount: Int = 1,
    val touchMajorPx: Float = 0f,
    val touchSize: Float = 0f,
    val isCanceledFlag: Boolean = false,
    val predictedX: Float? = null,
    val predictedY: Float? = null,
)

/**
 * Output of the 4-layer [InputRejectionFilter] telling the canvas whether to buffer,
 * emit buffered/live stroke samples, commit, or discard completely without leaving a dot.
 */
sealed interface InputFilterResult {
    /** Rejected from drawing pipeline (e.g. finger when drawWithFingers=false, palm, proximity lockout, mouse). */
    data object Rejected : InputFilterResult

    /** Contact is held in the Speculative Anti-Dot Buffer (< 3dp & < 45ms); do NOT render wet ink yet. */
    data object Buffered : InputFilterResult

    /** Speculative buffer passed validation (or active stroke continued); emit all [samples] in order. */
    data class EmitSamples(val samples: List<FilterTouchSample>, val isFirstPromotion: Boolean) : InputFilterResult

    /** Stroke finished cleanly; flush any remaining [trailingSamples] and commit. */
    data class CommitStroke(val trailingSamples: List<FilterTouchSample>) : InputFilterResult

    /** Active or buffered stroke was canceled (FLAG_CANCELED, palm, 2nd finger, or micro-tap digitizer noise). */
    data object CancelAndDiscard : InputFilterResult
}

/**
 * 4-Layer Industry-Standard Touch Rejection & Anti-Stray-Dot Filter (Apple PencilKit / GoodNotes model):
 *
 * 1. **Strict TOOL_TYPE & FLAG_CANCELED**:
 *    - When `drawWithFingers == false`, ONLY `STYLUS` and `STYLUS_ERASER` are accepted into drawing.
 *    - Any `UP` / `POINTER_UP` / `CANCEL` carrying Android 13+ `FLAG_CANCELED` immediately discards the stroke.
 * 2. **Stylus Proximity Lockout (500ms)**:
 *    - Records `lastStylusActivityMs` on any stylus hover or touch event.
 *    - Blocks any `FINGER` stroke start for 500ms after stylus activity (even when `drawWithFingers == true`),
 *      while leaving multi-touch navigation unaffected.
 * 3. **Speculative Touch Buffering (Anti-Dot Buffer)**:
 *    - Buffers new contacts until movement >= `3.dp` OR `45ms` elapses without multi-touch, large palm
 *      (`touchMajor > 35.dp` or `touchSize > 0.14f`), or cancel. Discards cleanly if palm/pinch intervenes.
 * 4. **Anti-Noise Micro-Tap Filter**:
 *    - Discards 1-point ghost digitizer noise (`duration < 12ms` && `maxRawPressure <= 0.005f`),
 *      while preserving intentional stylus dots (period `.`, dot on `i` with pressure `> 0.02f`).
 */
class InputRejectionFilter(
    density: Float = 2.0f,
    val stylusLockoutMs: Long = DEFAULT_STYLUS_LOCKOUT_MS,
    val speculativeWindowMs: Long = DEFAULT_SPECULATIVE_WINDOW_MS,
    val microTapMaxDurationMs: Long = DEFAULT_MICRO_TAP_MAX_DURATION_MS,
    val microTapMaxPressure: Float = DEFAULT_MICRO_TAP_MAX_PRESSURE,
    val intentionalDotMinPressure: Float = DEFAULT_INTENTIONAL_DOT_MIN_PRESSURE,
) {
    companion object {
        const val DEFAULT_STYLUS_LOCKOUT_MS = 500L
        const val DEFAULT_SPECULATIVE_WINDOW_MS = 45L
        const val DEFAULT_SPECULATIVE_DISTANCE_DP = 3f
        const val DEFAULT_PALM_TOUCH_MAJOR_DP = 35f
        const val DEFAULT_PALM_TOUCH_SIZE = 0.14f
        const val DEFAULT_MICRO_TAP_MAX_DURATION_MS = 12L
        const val DEFAULT_MICRO_TAP_MAX_PRESSURE = 0.005f
        const val DEFAULT_INTENTIONAL_DOT_MIN_PRESSURE = 0.02f
    }

    val speculativeDistancePx: Float = DEFAULT_SPECULATIVE_DISTANCE_DP * density.coerceAtLeast(0.5f)
    val palmTouchMajorPx: Float = DEFAULT_PALM_TOUCH_MAJOR_DP * density.coerceAtLeast(0.5f)

    var lastStylusActivityMs: Long = Long.MIN_VALUE
        private set

    private var activePointerId: Int? = null
    private var activePointerKind: PointerKind? = null
    private var strokeDownMs: Long = 0L
    private var strokeDownX: Float = 0f
    private var strokeDownY: Float = 0f
    private var totalDistancePx: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var maxRawPressure: Float = 0f
    private var sampleCount: Int = 0
    private var isPromoted: Boolean = false
    private val speculativeBuffer = ArrayList<FilterTouchSample>(16)

    val hasActiveOrBufferedStroke: Boolean
        get() = activePointerId != null

    val isCurrentlyBuffered: Boolean
        get() = activePointerId != null && !isPromoted

    /**
     * Layer 2: Record stylus hover/touch activity to enforce the 500ms Stylus Proximity Lockout.
     */
    fun recordStylusActivity(timestampMs: Long) {
        if (timestampMs > lastStylusActivityMs) {
            lastStylusActivityMs = timestampMs
        }
    }

    /**
     * Returns true if finger drawing is currently locked out because the stylus was active within 500ms.
     */
    fun isStylusProximityLocked(nowMs: Long): Boolean {
        val last = lastStylusActivityMs
        if (last == Long.MIN_VALUE) return false
        val delta = nowMs - last
        return delta in 0L..stylusLockoutMs
    }

    /**
     * Evaluates whether a non-stylus contact is a palm touch based on touchMajor (>35dp) or size.
     */
    fun isPalmContact(kind: PointerKind, touchMajorPx: Float, touchSize: Float): Boolean {
        if (kind == PointerKind.STYLUS || kind == PointerKind.STYLUS_ERASER) return false
        if (kind == PointerKind.PALM) return true
        if (touchMajorPx > palmTouchMajorPx) return true
        if (touchSize > DEFAULT_PALM_TOUCH_SIZE) return true
        return false
    }

    /**
     * Evaluates whether a pointer tool type is permitted into the drawing pipeline.
     */
    fun isAllowedToStartDrawing(
        kind: PointerKind,
        drawWithFingers: Boolean,
        nowMs: Long,
        touchMajorPx: Float = 0f,
        touchSize: Float = 0f,
    ): Boolean {
        if (kind == PointerKind.STYLUS || kind == PointerKind.STYLUS_ERASER) {
            return true
        }
        // Layer 1: When drawWithFingers == false, reject 100% of FINGER, PALM/UNKNOWN, MOUSE!
        if (!drawWithFingers) return false
        // Only FINGER can ever draw when drawWithFingers == true (never MOUSE or PALM/UNKNOWN)
        if (kind != PointerKind.FINGER) return false
        // Layer 2: 500ms Stylus Proximity Lockout blocks finger drawing even when drawWithFingers == true
        if (isStylusProximityLocked(nowMs)) return false
        // Large palm contact check
        if (isPalmContact(kind, touchMajorPx, touchSize)) return false
        return true
    }

    /**
     * Called when a 2nd finger arrives (e.g. Pinch-Zoom / 2-finger Pan/Undo).
     * Immediately discards any buffered/speculative finger stroke with ZERO dots left behind.
     */
    fun onMultiTouchStarted(): InputFilterResult {
        if (activePointerId == null) return InputFilterResult.Rejected
        resetStrokeState()
        return InputFilterResult.CancelAndDiscard
    }

    fun resetStrokeState() {
        activePointerId = null
        activePointerKind = null
        strokeDownMs = 0L
        totalDistancePx = 0f
        maxRawPressure = 0f
        sampleCount = 0
        isPromoted = false
        speculativeBuffer.clear()
    }

    /**
     * Main 4-layer gate for a touch sample.
     */
    fun processSample(
        sample: FilterTouchSample,
        drawWithFingers: Boolean,
    ): InputFilterResult {
        val isStylus = sample.pointerKind == PointerKind.STYLUS || sample.pointerKind == PointerKind.STYLUS_ERASER
        if (isStylus) {
            recordStylusActivity(sample.timestampMs)
        }

        // Layer 1B: Mandatory FLAG_CANCELED check on UP / POINTER_UP / CANCEL
        if (sample.isCanceledFlag || sample.phase == PointerPhase.CANCEL) {
            val hadStroke = activePointerId != null
            resetStrokeState()
            return if (hadStroke) InputFilterResult.CancelAndDiscard else InputFilterResult.Rejected
        }

        // Layer 1A & 2: Reject large palm contacts mid-gesture or at start
        if (isPalmContact(sample.pointerKind, sample.touchMajorPx, sample.touchSize)) {
            if (activePointerId == sample.pointerId) {
                resetStrokeState()
                return InputFilterResult.CancelAndDiscard
            }
            return InputFilterResult.Rejected
        }

        // Multi-touch while speculative or finger drawing -> discard buffered dot immediately
        if (sample.pointerCount >= 2 && !isStylus) {
            if (activePointerId != null) {
                resetStrokeState()
                return InputFilterResult.CancelAndDiscard
            }
            return InputFilterResult.Rejected
        }

        return when (sample.phase) {
            PointerPhase.HOVER_ENTER, PointerPhase.HOVER_MOVE, PointerPhase.HOVER_EXIT -> {
                InputFilterResult.Rejected
            }

            PointerPhase.DOWN -> {
                if (!isAllowedToStartDrawing(
                        kind = sample.pointerKind,
                        drawWithFingers = drawWithFingers,
                        nowMs = sample.timestampMs,
                        touchMajorPx = sample.touchMajorPx,
                        touchSize = sample.touchSize,
                    )
                ) {
                    return InputFilterResult.Rejected
                }

                resetStrokeState()
                activePointerId = sample.pointerId
                activePointerKind = sample.pointerKind
                strokeDownMs = sample.timestampMs
                strokeDownX = sample.screenX
                strokeDownY = sample.screenY
                lastX = sample.screenX
                lastY = sample.screenY
                totalDistancePx = 0f
                maxRawPressure = sample.rawPressure
                sampleCount = 1
                isPromoted = false
                speculativeBuffer.add(sample)
                // Layer 3: Hold in speculative buffer until movement >= 3dp or 45ms elapsed
                InputFilterResult.Buffered
            }

            PointerPhase.MOVE -> {
                if (activePointerId != sample.pointerId) return InputFilterResult.Rejected
                // If stylus activated during a finger stroke, cancel the finger stroke immediately
                if (activePointerKind == PointerKind.FINGER && isStylusProximityLocked(sample.timestampMs)) {
                    resetStrokeState()
                    return InputFilterResult.CancelAndDiscard
                }

                val stepDist = hypot(sample.screenX - lastX, sample.screenY - lastY)
                totalDistancePx += stepDist
                lastX = sample.screenX
                lastY = sample.screenY
                if (sample.rawPressure > maxRawPressure) maxRawPressure = sample.rawPressure
                sampleCount++

                if (isPromoted) {
                    InputFilterResult.EmitSamples(listOf(sample), isFirstPromotion = false)
                } else {
                    speculativeBuffer.add(sample)
                    val elapsedMs = (sample.timestampMs - strokeDownMs).coerceAtLeast(0L)
                    if (totalDistancePx >= speculativeDistancePx || elapsedMs >= speculativeWindowMs) {
                        isPromoted = true
                        val flushed = ArrayList(speculativeBuffer)
                        speculativeBuffer.clear()
                        InputFilterResult.EmitSamples(flushed, isFirstPromotion = true)
                    } else {
                        InputFilterResult.Buffered
                    }
                }
            }

            PointerPhase.UP -> {
                if (activePointerId != sample.pointerId) return InputFilterResult.Rejected
                val stepDist = hypot(sample.screenX - lastX, sample.screenY - lastY)
                totalDistancePx += stepDist
                if (sample.rawPressure > maxRawPressure) maxRawPressure = sample.rawPressure
                val durationMs = (sample.timestampMs - strokeDownMs).coerceAtLeast(0L)
                val kind = activePointerKind

                // Layer 4: Anti-Noise Micro-Tap Filter
                // Discard 1-point (or zero-movement) ghost digitizer blips with duration < 12ms and pressure <= 0.005f.
                // Preserve intentional stylus dots (period '.', dot on 'i') which have real pressure > 0.02f or normal duration.
                val isGhostMicroTap = !isPromoted &&
                    totalDistancePx < speculativeDistancePx &&
                    durationMs < microTapMaxDurationMs &&
                    maxRawPressure <= microTapMaxPressure

                // Also discard ultra-brief accidental finger taps (< 20ms & < 3dp) when drawing with finger
                val isAccidentalFingerBlip = !isPromoted &&
                    kind == PointerKind.FINGER &&
                    totalDistancePx < speculativeDistancePx &&
                    durationMs < 20L

                if (isGhostMicroTap || isAccidentalFingerBlip) {
                    resetStrokeState()
                    return InputFilterResult.CancelAndDiscard
                }

                // If still buffered (a genuine intentional dot, e.g. stylus dot on "i" with pressure > 0.02f),
                // verify stylus dots with near-zero pressure don't slip through while real dots pass cleanly.
                if (!isPromoted) {
                    val isStylusKind = kind == PointerKind.STYLUS || kind == PointerKind.STYLUS_ERASER
                    val hasIntentionalDotSignal = if (isStylusKind) {
                        maxRawPressure > intentionalDotMinPressure ||
                            (durationMs >= microTapMaxDurationMs && maxRawPressure > microTapMaxPressure)
                    } else {
                        durationMs >= 20L
                    }
                    if (!hasIntentionalDotSignal) {
                        resetStrokeState()
                        return InputFilterResult.CancelAndDiscard
                    }
                    val flushed = ArrayList(speculativeBuffer)
                    if (hypot(sample.screenX - lastX, sample.screenY - lastY) > 0.5f) {
                        flushed.add(sample)
                    }
                    resetStrokeState()
                    return InputFilterResult.CommitStroke(flushed)
                }

                resetStrokeState()
                InputFilterResult.CommitStroke(listOf(sample))
            }

            PointerPhase.CANCEL -> {
                resetStrokeState()
                InputFilterResult.CancelAndDiscard
            }
        }
    }
}
