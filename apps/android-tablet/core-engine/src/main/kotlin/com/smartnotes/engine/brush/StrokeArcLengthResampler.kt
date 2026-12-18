package com.smartnotes.engine.brush

import com.smartnotes.engine.model.StrokePoint
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Smooth Catmull-Rom Spline + Uniform Arc-Length Resampler.
 *
 * Eliminates dotted/broken strokes during fast stylus or finger movements across the screen:
 * - Evaluates smooth Catmull-Rom splines between raw input samples (no polygonal kinks)
 * - Emits uniformly spaced sub-points at `stepDistance = (currentStrokeWidth * brushSpacingFactor).coerceIn(1.2f, 6.0f)`
 * - Linearly interpolates `pressure`, `tilt`, `orientation` (shortest-angle), and `dt` for every sub-point
 * - Designed to run once incrementally / on ACTION_UP and be cached (ZERO per-frame resampling in onDraw!).
 */
object StrokeArcLengthResampler {

    fun computeStepDistance(currentStrokeWidth: Float, brushSpacingFactor: Float = 0.16f): Float =
        (currentStrokeWidth * brushSpacingFactor.coerceIn(0.06f, 0.60f)).coerceIn(1.2f, 6.0f)

    fun resample(
        points: List<StrokePoint>,
        currentStrokeWidth: Float,
        brushSpacingFactor: Float = 0.16f,
        maxOutputPoints: Int = 2800,
    ): List<StrokePoint> {
        if (points.size < 2) return points

        // Compute total chord length to guard against extreme multi-thousand-px strokes
        var approxTotalLen = 0f
        for (i in 1 until points.size) {
            approxTotalLen += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        if (approxTotalLen < 0.25f) return points

        val desiredStep = computeStepDistance(currentStrokeWidth, brushSpacingFactor)
        val minStepForCap = approxTotalLen / (maxOutputPoints - 2).coerceAtLeast(1)
        val stepDistance = maxOf(desiredStep, minStepForCap)

        val out = ArrayList<StrokePoint>((approxTotalLen / stepDistance).toInt().coerceIn(4, maxOutputPoints) + 4)
        out += points.first()

        var carryDist = 0f
        var prevX = points[0].x
        var prevY = points[0].y

        for (i in 0 until points.lastIndex) {
            val p0 = points[(i - 1).coerceAtLeast(0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[(i + 2).coerceAtMost(points.lastIndex)]

            val chord = hypot(p2.x - p1.x, p2.y - p1.y)
            if (chord < 0.05f) continue

            // Fine spline evaluation grid per segment so arc-length stepping is accurate even on huge fast jumps
            val subDivs = ceil((chord / (stepDistance * 0.5f)).toDouble()).toInt().coerceIn(2, 64)
            for (s in 1..subDivs) {
                val t = s.toFloat() / subDivs.toFloat()
                val cx = catmullRom(p0.x, p1.x, p2.x, p3.x, t)
                val cy = catmullRom(p0.y, p1.y, p2.y, p3.y, t)
                val segLen = hypot(cx - prevX, cy - prevY)
                if (segLen < 0.001f) continue

                var remaining = segLen
                var localPrevX = prevX
                var localPrevY = prevY
                val tPrev = (s - 1).toFloat() / subDivs.toFloat()

                while (carryDist + remaining >= stepDistance && out.size < maxOutputPoints - 1) {
                    val needed = stepDistance - carryDist
                    val frac = (needed / remaining).coerceIn(0f, 1f)
                    val sx = localPrevX + (cx - localPrevX) * frac
                    val sy = localPrevY + (cy - localPrevY) * frac
                    val tSample = (tPrev + (t - tPrev) * frac).coerceIn(0f, 1f)

                    out += StrokePoint(
                        x = sx,
                        y = sy,
                        p = lerp(p1.p, p2.p, tSample),
                        tilt = lerp(p1.tilt, p2.tilt, tSample),
                        rot = lerpAngle(p1.rot, p2.rot, tSample),
                        dt = (p1.dt + ((p2.dt - p1.dt) * tSample).toLong()).coerceAtLeast(0L),
                    )
                    localPrevX = sx
                    localPrevY = sy
                    remaining -= needed
                    carryDist = 0f
                }
                carryDist += remaining
                prevX = cx
                prevY = cy
            }
        }

        val last = points.last()
        val lastOut = out.last()
        if (hypot(last.x - lastOut.x, last.y - lastOut.y) > 0.2f) {
            out += last
        }
        return out
    }

    private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            (2f * p1) +
                (-p0 + p2) * t +
                (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                (-p0 + 3f * p1 - 3f * p2 + p3) * t3
            )
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpAngle(a: Float, b: Float, t: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        var diff = (b - a) % twoPi
        if (diff > PI) diff -= twoPi
        if (diff < -PI) diff += twoPi
        return a + diff * t
    }
}
