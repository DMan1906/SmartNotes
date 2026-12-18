package com.smartnotes.engine.tools

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class RulerState(
    val visible: Boolean = false,
    val centerX: Float = 400f,
    val centerY: Float = 400f,
    val angleDegrees: Float = 0f,
    val snappedToMagneticAngle: Boolean = false,
)

data class RulerLineProjection(
    val projectedX: Float,
    val projectedY: Float,
    val lengthPx: Float,
    val lengthMm: Float,
    val angleDegrees: Float,
    val didSnapToAngle: Boolean,
)

/**
 * Magnetic Ruler & Protractor supporting auto-snap to 0, 15, 30, 45, 90 degrees (and symmetric quadrants),
 * live length readout in mm & px, and straight-edge stroke projection.
 */
object RulerAndProtractor {

    // Magnetic snap angles covering 0, 15, 30, 45, 60, 75, 90 and full 360 symmetry
    private val SNAP_ANGLES_DEG = listOf(
        0f, 15f, 30f, 45f, 60f, 75f, 90f,
        105f, 120f, 135f, 150f, 165f, 180f,
        -15f, -30f, -45f, -60f, -75f, -90f,
        -105f, -120f, -135f, -150f, -165f, -180f,
    )

    const val MAGNETIC_THRESHOLD_DEG = 3.5f

    /**
     * Snaps [rawAngleDegrees] to nearest magnetic angle when within [thresholdDeg].
     * Returns Pair(finalAngleDegrees, didSnap).
     */
    fun snapAngle(
        rawAngleDegrees: Float,
        thresholdDeg: Float = MAGNETIC_THRESHOLD_DEG,
    ): Pair<Float, Boolean> {
        var normalized = rawAngleDegrees % 360f
        if (normalized > 180f) normalized -= 360f
        if (normalized < -180f) normalized += 360f

        for (target in SNAP_ANGLES_DEG) {
            if (abs(normalized - target) <= thresholdDeg) {
                val canonical = if (target == -180f) 180f else target
                return canonical to true
            }
        }
        return normalized to false
    }

    /**
     * Projects a stylus point onto the ruler's active straight edge and computes live length in px & mm.
     * Xiaomi Pad 8 Pro display is ~309 PPI (12.15 px/mm).
     */
    fun projectStrokePoint(
        startX: Float,
        startY: Float,
        currentX: Float,
        currentY: Float,
        ruler: RulerState,
        ppi: Float = 309f,
    ): RulerLineProjection {
        val rad = Math.toRadians(ruler.angleDegrees.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()

        val vx = currentX - startX
        val vy = currentY - startY
        val along = vx * dirX + vy * dirY

        val projX = startX + along * dirX
        val projY = startY + along * dirY
        val lengthPx = hypot(projX - startX, projY - startY)
        val lengthMm = (lengthPx / ppi) * 25.4f

        val (snappedAngle, didSnap) = snapAngle(ruler.angleDegrees)
        return RulerLineProjection(
            projectedX = projX,
            projectedY = projY,
            lengthPx = lengthPx,
            lengthMm = (lengthMm * 10f).roundToInt() / 10f,
            angleDegrees = snappedAngle,
            didSnapToAngle = didSnap,
        )
    }

    fun computeLineAngleDegrees(x1: Float, y1: Float, x2: Float, y2: Float): Float =
        Math.toDegrees(atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())).toFloat()
}
