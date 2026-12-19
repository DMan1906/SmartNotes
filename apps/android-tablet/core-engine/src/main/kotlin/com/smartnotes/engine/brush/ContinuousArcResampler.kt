package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Stateful Continuous Arc-Length + Catmull-Rom Spline Resampler (Procreate / Concepts model).
 *
 * Solves broken/dotted strokes permanently:
 * - Maintains a persistent [residualDistance] accumulator across the ENTIRE stroke lifecycle
 *   (`onDown` -> multiple `onMove` batches -> `onUp`). Never resets between `ACTION_MOVE` calls!
 * - Uses rolling Catmull-Rom spline evaluation between control points so rapid movements
 *   produce smooth, gap-free curves rather than polygonal kinks or dotted gaps.
 * - Adaptive step: `step = (currentRadius * spacingFactor).coerceIn(0.8f, 4.0f)`
 *   (`0.20f` for Pencil/Charcoal/Watercolor/Airbrush, `0.15f` for Ink/Ribbon).
 * - Guarantees an emitted sample at `ACTION_DOWN` and a final closing sample at `ACTION_UP`,
 *   smoothly interpolating `x, y, pressure, tilt, orientation (shortest-angle), dt`.
 */
class ContinuousArcResampler(
    private var currentRadius: Float = 4f,
    private var spacingFactor: Float = 0.20f,
) {
    private val rawControlPoints = ArrayList<StrokePoint>(128)
    private val emittedPoints = ArrayList<StrokePoint>(512)

    /** Persistent distance remainder carried seamlessly across consecutive ACTION_MOVE calls. */
    var residualDistance: Float = 0f
        private set

    private var committedSegmentIndex: Int = 0
    private var lastEvalX: Float = 0f
    private var lastEvalY: Float = 0f

    fun reset(radius: Float = currentRadius, spacing: Float = spacingFactor) {
        currentRadius = radius.coerceAtLeast(0.5f)
        spacingFactor = spacing.coerceIn(0.08f, 0.50f)
        rawControlPoints.clear()
        emittedPoints.clear()
        residualDistance = 0f
        committedSegmentIndex = 0
        lastEvalX = 0f
        lastEvalY = 0f
    }

    fun currentStep(): Float = computeStep(currentRadius, spacingFactor)

    /**
     * Begins a new stroke at `ACTION_DOWN`, emitting the guaranteed initial sample.
     */
    fun onDown(point: StrokePoint, radius: Float, spacing: Float): List<StrokePoint> {
        reset(radius, spacing)
        rawControlPoints.add(point)
        emittedPoints.add(point)
        lastEvalX = point.x
        lastEvalY = point.y
        return listOf(point)
    }

    /**
     * Appends a raw sample (historical or current) during `ACTION_MOVE`, advancing the Catmull-Rom
     * spline while preserving [residualDistance] across calls. Returns newly emitted sub-points.
     */
    fun onMove(point: StrokePoint, radius: Float = currentRadius): List<StrokePoint> {
        currentRadius = radius.coerceAtLeast(0.5f)
        if (rawControlPoints.isEmpty()) {
            return onDown(point, currentRadius, spacingFactor)
        }
        val prev = rawControlPoints.last()
        if (hypot(point.x - prev.x, point.y - prev.y) < 0.05f) {
            return emptyList()
        }
        rawControlPoints.add(point)

        val newlyEmitted = ArrayList<StrokePoint>(16)
        // As soon as we have at least 3 control points, we can finalize segment (n-3 -> n-2)
        // with true lookahead p3 = raw[n-1]!
        while (committedSegmentIndex < rawControlPoints.size - 2) {
            val i = committedSegmentIndex
            val p0 = rawControlPoints[(i - 1).coerceAtLeast(0)]
            val p1 = rawControlPoints[i]
            val p2 = rawControlPoints[i + 1]
            val p3 = rawControlPoints[i + 2]
            emitSplineSegment(p0, p1, p2, p3, newlyEmitted)
            committedSegmentIndex++
        }
        return newlyEmitted
    }

    /**
     * Finalizes the stroke at `ACTION_UP`, flushing the trailing segment and guaranteeing
     * a closing sample at the lift point.
     */
    fun onUp(point: StrokePoint? = null): List<StrokePoint> {
        val newlyEmitted = ArrayList<StrokePoint>(16)
        if (point != null && rawControlPoints.isNotEmpty()) {
            val prev = rawControlPoints.last()
            if (hypot(point.x - prev.x, point.y - prev.y) >= 0.05f) {
                rawControlPoints.add(point)
            }
        }
        // Flush all remaining segments including the final segment using duplicated end tangent
        while (committedSegmentIndex < rawControlPoints.lastIndex) {
            val i = committedSegmentIndex
            val p0 = rawControlPoints[(i - 1).coerceAtLeast(0)]
            val p1 = rawControlPoints[i]
            val p2 = rawControlPoints[i + 1]
            val p3 = rawControlPoints[(i + 2).coerceAtMost(rawControlPoints.lastIndex)]
            emitSplineSegment(p0, p1, p2, p3, newlyEmitted)
            committedSegmentIndex++
        }
        // Guarantee final stamp at ACTION_UP exact end point
        if (rawControlPoints.isNotEmpty()) {
            val endPt = rawControlPoints.last()
            val lastOut = emittedPoints.lastOrNull()
            if (lastOut == null || hypot(endPt.x - lastOut.x, endPt.y - lastOut.y) > 0.15f) {
                emittedPoints.add(endPt)
                newlyEmitted.add(endPt)
            }
        }
        return newlyEmitted
    }

    /**
     * Returns all committed resampled points plus a non-mutating live preview tail up to the latest
     * raw point (so wet ink reaches the exact stylus tip with zero latency and zero gaps!).
     */
    fun getPointsWithLiveTail(): List<StrokePoint> {
        if (rawControlPoints.isEmpty()) return emptyList()
        if (committedSegmentIndex >= rawControlPoints.lastIndex) return emittedPoints.toList()

        val result = ArrayList<StrokePoint>(emittedPoints.size + 24)
        result.addAll(emittedPoints)

        // Temporarily project the uncommitted trailing segment without mutating residualDistance
        var tempResidual = residualDistance
        var tempPrevX = lastEvalX
        var tempPrevY = lastEvalY
        val step = currentStep()
        val i = committedSegmentIndex
        if (i < rawControlPoints.lastIndex) {
            val p0 = rawControlPoints[(i - 1).coerceAtLeast(0)]
            val p1 = rawControlPoints[i]
            val p2 = rawControlPoints[i + 1]
            val p3 = rawControlPoints[(i + 2).coerceAtMost(rawControlPoints.lastIndex)]
            val chord = hypot(p2.x - p1.x, p2.y - p1.y)
            if (chord >= 0.05f) {
                val subDivs = ceil((chord / (step * 0.5f)).toDouble()).toInt().coerceIn(2, 48)
                for (s in 1..subDivs) {
                    val t = s.toFloat() / subDivs.toFloat()
                    val tPrev = (s - 1).toFloat() / subDivs.toFloat()
                    val cx = catmullRom(p0.x, p1.x, p2.x, p3.x, t)
                    val cy = catmullRom(p0.y, p1.y, p2.y, p3.y, t)
                    var remaining = hypot(cx - tempPrevX, cy - tempPrevY)
                    if (remaining < 1e-4f) continue
                    var lx = tempPrevX
                    var ly = tempPrevY
                    while (tempResidual + remaining >= step) {
                        val needed = step - tempResidual
                        val frac = (needed / remaining).coerceIn(0f, 1f)
                        val sx = lx + (cx - lx) * frac
                        val sy = ly + (cy - ly) * frac
                        val tSample = (tPrev + (t - tPrev) * frac).coerceIn(0f, 1f)
                        result.add(interpolateAttr(p1, p2, sx, sy, tSample))
                        lx = sx
                        ly = sy
                        remaining -= needed
                        tempResidual = 0f
                    }
                    tempResidual += remaining
                    tempPrevX = cx
                    tempPrevY = cy
                }
            }
            val tip = rawControlPoints.last()
            val lastOut = result.lastOrNull()
            if (lastOut == null || hypot(tip.x - lastOut.x, tip.y - lastOut.y) > 0.25f) {
                result.add(tip)
            }
        }
        return result
    }

    fun getEmittedPoints(): List<StrokePoint> = emittedPoints.toList()

    private fun emitSplineSegment(
        p0: StrokePoint,
        p1: StrokePoint,
        p2: StrokePoint,
        p3: StrokePoint,
        newlyEmitted: MutableList<StrokePoint>,
    ) {
        val step = currentStep()
        val chord = hypot(p2.x - p1.x, p2.y - p1.y)
        if (chord < 0.02f) return

        val subDivs = ceil((chord / (step * 0.5f)).toDouble()).toInt().coerceIn(2, 64)
        for (s in 1..subDivs) {
            val t = s.toFloat() / subDivs.toFloat()
            val tPrev = (s - 1).toFloat() / subDivs.toFloat()
            val cx = catmullRom(p0.x, p1.x, p2.x, p3.x, t)
            val cy = catmullRom(p0.y, p1.y, p2.y, p3.y, t)
            var remaining = hypot(cx - lastEvalX, cy - lastEvalY)
            if (remaining < 1e-4f) continue

            var lx = lastEvalX
            var ly = lastEvalY
            while (residualDistance + remaining >= step) {
                val needed = step - residualDistance
                val frac = (needed / remaining).coerceIn(0f, 1f)
                val sx = lx + (cx - lx) * frac
                val sy = ly + (cy - ly) * frac
                val tSample = (tPrev + (t - tPrev) * frac).coerceIn(0f, 1f)
                val pt = interpolateAttr(p1, p2, sx, sy, tSample)
                emittedPoints.add(pt)
                newlyEmitted.add(pt)
                lx = sx
                ly = sy
                remaining -= needed
                residualDistance = 0f
            }
            residualDistance += remaining
            lastEvalX = cx
            lastEvalY = cy
        }
    }

    companion object {
        fun computeStep(currentRadius: Float, spacingFactor: Float): Float =
            (currentRadius.coerceAtLeast(0.5f) * spacingFactor.coerceIn(0.08f, 0.50f)).coerceIn(0.8f, 4.0f)

        fun defaultSpacingFactorFor(tool: BrushTool): Float = when (tool) {
            BrushTool.BALLPOINT_PEN,
            BrushTool.GEL_PEN,
            BrushTool.FOUNTAIN_PEN,
            BrushTool.CALLIGRAPHY_PEN,
            BrushTool.FLAT_ITALIC_NIB,
            BrushTool.BRUSH_LETTERING,
            BrushTool.INKING_GPEN,
            BrushTool.HIGHLIGHTER,
            BrushTool.ALCOHOL_MARKER,
            BrushTool.ALCOHOL_BRUSH_MARKER,
            BrushTool.TECHNICAL_PEN,
            BrushTool.FINELINER -> 0.15f
            else -> 0.20f // Pencil, Charcoal, Watercolor, Airbrush, Oil, Stippling
        }

        /**
         * Resamples an entire stroke in one pass using the exact same continuous residualDistance
         * + Catmull-Rom algorithm (guaranteed start & end points, zero gaps!).
         */
        fun resampleStroke(
            points: List<StrokePoint>,
            baseWidth: Float,
            spacingFactor: Float = 0.20f,
            maxOutputPoints: Int = 8000,
        ): List<StrokePoint> {
            if (points.size < 2) return points
            val radius = (baseWidth * 0.5f).coerceAtLeast(0.5f)
            var totalLen = 0f
            for (i in 1 until points.size) {
                totalLen += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
            }
            if (totalLen < 0.2f) return points

            val desiredStep = computeStep(radius, spacingFactor)
            val safeStep = maxOf(desiredStep, totalLen / (maxOutputPoints - 2).coerceAtLeast(1))
            val effectiveSpacing = (safeStep / radius).coerceIn(0.08f, 0.50f)

            val resampler = ContinuousArcResampler(radius, effectiveSpacing)
            resampler.onDown(points.first(), radius, effectiveSpacing)
            for (i in 1 until points.lastIndex) {
                resampler.onMove(points[i], radius)
            }
            resampler.onUp(points.last())
            return resampler.getEmittedPoints()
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

        private fun interpolateAttr(
            p1: StrokePoint,
            p2: StrokePoint,
            x: Float,
            y: Float,
            t: Float,
        ): StrokePoint = StrokePoint(
            x = x,
            y = y,
            p = p1.p + (p2.p - p1.p) * t,
            tilt = p1.tilt + (p2.tilt - p1.tilt) * t,
            rot = lerpAngle(p1.rot, p2.rot, t),
            dt = (p1.dt + ((p2.dt - p1.dt) * t).toLong()).coerceAtLeast(0L),
        )

        private fun lerpAngle(a: Float, b: Float, t: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var diff = (b - a) % twoPi
            if (diff > PI) diff -= twoPi
            if (diff < -PI) diff += twoPi
            return a + diff * t
        }
    }
}
