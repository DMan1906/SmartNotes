package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import java.util.UUID
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Result of geometrically splitting a [VectorStroke] against an eraser circle or eraser sweep path.
 */
data class StrokeSplitResult(
    val wasModified: Boolean,
    val subStrokes: List<VectorStroke>,
)

/**
 * Industry-standard Geometric Stroke Splitter (GoodNotes / Concepts precision partial eraser).
 *
 * - Converts closed geometric shapes (RECTANGLE, SQUARE, TRIANGLE, CIRCLE, ELLIPSE, POLYGON)
 *   into dense closed polylines prior to splitting so individual sides or arcs can be cleanly erased.
 * - Computes exact analytical circle-segment intersections and linearly interpolates
 *   `(x, y, pressure, tilt, orientation, dt)` for razor-sharp cut endpoints with zero jagged edges.
 * - Emits 0, 1, or multiple independent [VectorStroke] fragments preserving identical brush metadata,
 *   filtering out residual micro-fragments (`< 2` points or arc length `< 1.5f`).
 */
object StrokeSplitter {

    const val MIN_FRAGMENT_POINTS: Int = 2
    const val MIN_FRAGMENT_LENGTH: Float = 1.5f

    private val CLOSED_SHAPE_TYPES = setOf(
        ShapeType.RECTANGLE,
        ShapeType.SQUARE,
        ShapeType.TRIANGLE,
        ShapeType.POLYGON,
        ShapeType.CIRCLE,
        ShapeType.ELLIPSE,
    )

    /**
     * Splits [stroke] against a single eraser circle `(eraserX, eraserY, eraserRadius)`.
     */
    fun splitStrokeByCircle(
        stroke: VectorStroke,
        eraserX: Float,
        eraserY: Float,
        eraserRadius: Float,
        idGenerator: () -> String = { "str_${UUID.randomUUID().toString().replace("-", "").take(12)}" },
    ): StrokeSplitResult {
        val r = eraserRadius.coerceAtLeast(0.5f)
        val circleBox = BoundingBox(eraserX - r, eraserY - r, eraserX + r, eraserY + r)
        if (!stroke.bbox.expandBy(r + stroke.baseWidth * 0.5f).intersects(circleBox)) {
            return StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
        }
        if (stroke.points.isEmpty()) {
            return StrokeSplitResult(wasModified = true, subStrokes = emptyList())
        }

        // Single-point dot stroke
        if (stroke.points.size == 1) {
            val pt = stroke.points[0]
            val inside = hypot(pt.x - eraserX, pt.y - eraserY) <= r
            return if (inside) {
                StrokeSplitResult(wasModified = true, subStrokes = emptyList())
            } else {
                StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
            }
        }

        val wasClosedShape = stroke.shapeType in CLOSED_SHAPE_TYPES
        val workingPoints = if (wasClosedShape) {
            densifyShapeContour(stroke.points, maxStep = (r * 0.25f).coerceIn(2.0f, 8.0f), forceClose = true)
        } else {
            stroke.points
        }

        val (modified, chains) = splitPolylineByCircle(
            points = workingPoints,
            cx = eraserX,
            cy = eraserY,
            radius = r,
            wasClosedContour = wasClosedShape,
        )
        if (!modified) {
            return StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
        }

        val validChains = chains.filter { chain ->
            chain.size >= MIN_FRAGMENT_POINTS && polylineLength(chain) >= MIN_FRAGMENT_LENGTH
        }

        val subStrokes = validChains.map { pts ->
            stroke.copy(
                strokeId = idGenerator(),
                bbox = BoundingBox.fromPoints(pts),
                points = pts,
                // Once split, a closed sharp shape becomes open freehand contour segments
                shapeType = if (wasClosedShape) ShapeType.FREEHAND else stroke.shapeType,
            )
        }
        return StrokeSplitResult(wasModified = true, subStrokes = subStrokes)
    }

    /**
     * Splits [stroke] against a continuous eraser drag polyline [eraserPoints] with radius [eraserRadius].
     * Automatically subdivides fast eraser sweeps so no thin line is ever skipped.
     */
    fun splitStrokeByEraserPath(
        stroke: VectorStroke,
        eraserPoints: List<StrokePoint>,
        eraserRadius: Float,
        idGenerator: () -> String = { "str_${UUID.randomUUID().toString().replace("-", "").take(12)}" },
    ): StrokeSplitResult {
        if (eraserPoints.isEmpty()) {
            return StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
        }
        val r = eraserRadius.coerceAtLeast(0.5f)
        val eraserBox = BoundingBox.fromPoints(eraserPoints).expandBy(r + stroke.baseWidth * 0.5f)
        if (!stroke.bbox.intersects(eraserBox)) {
            return StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
        }

        // Build dense circle centers along eraser sweep so fast drags never tunnel over strokes
        val centers = buildDenseEraserCenters(eraserPoints, maxStep = (r * 0.45f).coerceAtLeast(2.0f))

        var currentList = listOf(stroke)
        var anyModified = false

        for ((cx, cy) in centers) {
            if (currentList.isEmpty()) break
            val nextList = ArrayList<VectorStroke>(currentList.size)
            for (piece in currentList) {
                val res = splitStrokeByCircle(piece, cx, cy, r, idGenerator)
                if (res.wasModified) anyModified = true
                nextList.addAll(res.subStrokes)
            }
            currentList = nextList
        }

        return if (anyModified) {
            StrokeSplitResult(wasModified = true, subStrokes = currentList)
        } else {
            StrokeSplitResult(wasModified = false, subStrokes = listOf(stroke))
        }
    }

    /**
     * Fast short-circuit intersection test for Whole-Stroke Eraser (Phase 2 commit).
     * Rejects non-overlapping segments immediately via AABB before quadratic math.
     */
    fun intersectsEraserPath(
        stroke: VectorStroke,
        eraserPoints: List<StrokePoint>,
        eraserRadius: Float,
    ): Boolean {
        if (eraserPoints.isEmpty() || stroke.points.isEmpty()) return false
        val r = (eraserRadius + stroke.baseWidth * 0.4f).coerceAtLeast(1f)
        val eraserBox = BoundingBox.fromPoints(eraserPoints).expandBy(r)
        if (!stroke.bbox.intersects(eraserBox)) return false
        val rSq = r * r
        val centers = buildDenseEraserCenters(eraserPoints, maxStep = (r * 0.6f).coerceAtLeast(3.0f))
        if (stroke.points.size == 1) {
            val p = stroke.points[0]
            return centers.any { (cx, cy) ->
                val dx = p.x - cx
                val dy = p.y - cy
                dx * dx + dy * dy <= rSq
            }
        }
        for (i in 0 until stroke.points.lastIndex) {
            val a = stroke.points[i]
            val b = stroke.points[i + 1]
            val segMinX = minOf(a.x, b.x) - r
            val segMaxX = maxOf(a.x, b.x) + r
            val segMinY = minOf(a.y, b.y) - r
            val segMaxY = maxOf(a.y, b.y) + r
            val dx = b.x - a.x
            val dy = b.y - a.y
            val lenSq = dx * dx + dy * dy
            for ((cx, cy) in centers) {
                if (cx < segMinX || cx > segMaxX || cy < segMinY || cy > segMaxY) continue
                val t = if (lenSq > 1e-6f) (((cx - a.x) * dx + (cy - a.y) * dy) / lenSq).coerceIn(0f, 1f) else 0f
                val px = a.x + dx * t - cx
                val py = a.y + dy * t - cy
                if (px * px + py * py <= rSq) return true
            }
        }
        return false
    }

    /**
     * Densifies a geometric shape contour into uniform segments of at most [maxStep] world units,
     * optionally closing the polygon ring if the last vertex does not match the first.
     */
    fun densifyShapeContour(
        points: List<StrokePoint>,
        maxStep: Float = 4.0f,
        forceClose: Boolean = true,
    ): List<StrokePoint> {
        if (points.size < 2) return points
        val closedInput = if (forceClose && hypot(points.last().x - points.first().x, points.last().y - points.first().y) > 0.5f) {
            points + points.first().copy(dt = points.last().dt + 8L)
        } else {
            points
        }

        val step = maxStep.coerceAtLeast(1.0f)
        val out = ArrayList<StrokePoint>(closedInput.size * 4)
        out += closedInput.first()
        for (i in 0 until closedInput.lastIndex) {
            val a = closedInput[i]
            val b = closedInput[i + 1]
            val segLen = hypot(b.x - a.x, b.y - a.y)
            if (segLen < 1e-4f) continue
            val divs = ceil((segLen / step).toDouble()).toInt().coerceAtLeast(1)
            for (d in 1..divs) {
                val t = d.toFloat() / divs.toFloat()
                out += interpolatePoint(a, b, t)
            }
        }
        return out
    }

    private fun buildDenseEraserCenters(
        eraserPoints: List<StrokePoint>,
        maxStep: Float,
    ): List<Pair<Float, Float>> {
        if (eraserPoints.size == 1) return listOf(eraserPoints[0].x to eraserPoints[0].y)
        val out = ArrayList<Pair<Float, Float>>(eraserPoints.size * 2)
        out += eraserPoints[0].x to eraserPoints[0].y
        for (i in 0 until eraserPoints.lastIndex) {
            val a = eraserPoints[i]
            val b = eraserPoints[i + 1]
            val dist = hypot(b.x - a.x, b.y - a.y)
            if (dist < 1e-4f) continue
            val divs = ceil((dist / maxStep).toDouble()).toInt().coerceAtLeast(1)
            for (d in 1..divs) {
                val t = d.toFloat() / divs.toFloat()
                out += (a.x + (b.x - a.x) * t) to (a.y + (b.y - a.y) * t)
            }
        }
        return out
    }

    /**
     * Exact analytical circle-segment polyline splitter.
     */
    private fun splitPolylineByCircle(
        points: List<StrokePoint>,
        cx: Float,
        cy: Float,
        radius: Float,
        wasClosedContour: Boolean,
    ): Pair<Boolean, List<List<StrokePoint>>> {
        val rSq = radius * radius
        val chains = mutableListOf<MutableList<StrokePoint>>()
        var current = mutableListOf<StrokePoint>()
        var anyErased = false

        fun flushCurrent() {
            if (current.isNotEmpty()) {
                chains += current
                current = mutableListOf()
            }
        }

        fun appendDistinct(list: MutableList<StrokePoint>, pt: StrokePoint) {
            val last = list.lastOrNull()
            if (last == null || hypot(pt.x - last.x, pt.y - last.y) > 1e-3f) {
                list += pt
            }
        }

        val minCx = cx - radius
        val maxCx = cx + radius
        val minCy = cy - radius
        val maxCy = cy + radius

        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]

            // Fast AABB reject per segment before quadratic circle math
            if ((a.x < minCx && b.x < minCx) ||
                (a.x > maxCx && b.x > maxCx) ||
                (a.y < minCy && b.y < minCy) ||
                (a.y > maxCy && b.y > maxCy)
            ) {
                appendDistinct(current, a)
                appendDistinct(current, b)
                continue
            }

            val dx = b.x - a.x
            val dy = b.y - a.y
            val fx = a.x - cx
            val fy = a.y - cy

            val qa = dx * dx + dy * dy
            val qb = 2f * (fx * dx + fy * dy)
            val qc = fx * fx + fy * fy - rSq

            if (qa < 1e-8f) {
                if (qc > 0f) {
                    appendDistinct(current, a)
                } else {
                    anyErased = true
                    flushCurrent()
                }
                continue
            }

            val disc = qb * qb - 4f * qa * qc
            if (disc <= 0f) {
                // Line does not enter the interior of the circle -> segment is completely outside
                appendDistinct(current, a)
                appendDistinct(current, b)
                continue
            }

            val sqrtDisc = sqrt(disc)
            val inv2a = 0.5f / qa
            val t1 = (-qb - sqrtDisc) * inv2a
            val t2 = (-qb + sqrtDisc) * inv2a

            // Completely outside the [0, 1] segment
            if (t2 <= 0f || t1 >= 1f) {
                appendDistinct(current, a)
                appendDistinct(current, b)
                continue
            }

            // Otherwise, at least part of the segment lies inside the eraser circle!
            anyErased = true

            // Segment completely inside the circle
            if (t1 <= 0f && t2 >= 1f) {
                flushCurrent()
                continue
            }

            // Part 1: Outside prefix [0, t1] (enters circle at t1)
            if (t1 > 0f && t1 < 1f) {
                appendDistinct(current, a)
                appendDistinct(current, interpolatePoint(a, b, t1))
                flushCurrent()
            } else {
                // Segment started inside circle
                flushCurrent()
            }

            // Part 2: Outside suffix [t2, 1] (exits circle at t2)
            if (t2 > 0f && t2 < 1f) {
                appendDistinct(current, interpolatePoint(a, b, t2))
                appendDistinct(current, b)
            }
        }
        flushCurrent()

        if (!anyErased) {
            return false to listOf(points)
        }

        // If the original contour was closed (e.g. a circle or rectangle) and the eraser did NOT cut
        // across index 0, seamlessly join the last chain and first chain so a single side-cut yields
        // 1 continuous open contour instead of 2 pieces artificially split at vertex 0.
        if (wasClosedContour && chains.size >= 2) {
            val firstChain = chains.first()
            val lastChain = chains.last()
            if (firstChain.isNotEmpty() && lastChain.isNotEmpty()) {
                val seamDist = hypot(
                    lastChain.last().x - firstChain.first().x,
                    lastChain.last().y - firstChain.first().y,
                )
                if (seamDist <= 1.0f) {
                    val merged = ArrayList<StrokePoint>(lastChain.size + firstChain.size)
                    merged.addAll(lastChain)
                    for (idx in 1 until firstChain.size) {
                        merged.add(firstChain[idx])
                    }
                    chains.removeAt(chains.lastIndex)
                    chains[0] = merged
                }
            }
        }

        return true to chains
    }

    fun polylineLength(points: List<StrokePoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    private fun interpolatePoint(a: StrokePoint, b: StrokePoint, t: Float): StrokePoint {
        val u = t.coerceIn(0f, 1f)
        return StrokePoint(
            x = a.x + (b.x - a.x) * u,
            y = a.y + (b.y - a.y) * u,
            p = a.p + (b.p - a.p) * u,
            tilt = a.tilt + (b.tilt - a.tilt) * u,
            rot = lerpAngle(a.rot, b.rot, u),
            dt = (a.dt + ((b.dt - a.dt) * u).toLong()).coerceAtLeast(0L),
        )
    }

    private fun lerpAngle(a: Float, b: Float, t: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        var diff = (b - a) % twoPi
        if (diff > PI) diff -= twoPi
        if (diff < -PI) diff += twoPi
        return a + diff * t
    }
}
