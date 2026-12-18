package com.smartnotes.engine.smart

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.stylus.HapticCue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class RecognizedShapeKind {
    LINE,
    ARROW,
    CIRCLE,
    ELLIPSE,
    RECTANGLE,
    SQUARE,
    TRIANGLE,
    POLYGON,
    ARC,
}

fun RecognizedShapeKind.toShapeType(): ShapeType = when (this) {
    RecognizedShapeKind.LINE -> ShapeType.LINE
    RecognizedShapeKind.ARROW -> ShapeType.ARROW
    RecognizedShapeKind.CIRCLE -> ShapeType.CIRCLE
    RecognizedShapeKind.ELLIPSE -> ShapeType.ELLIPSE
    RecognizedShapeKind.RECTANGLE -> ShapeType.RECTANGLE
    RecognizedShapeKind.SQUARE -> ShapeType.SQUARE
    RecognizedShapeKind.TRIANGLE -> ShapeType.TRIANGLE
    RecognizedShapeKind.POLYGON -> ShapeType.POLYGON
    RecognizedShapeKind.ARC -> ShapeType.ARC
}

data class ShapeSnapResult(
    val kind: RecognizedShapeKind,
    val snappedPoints: List<StrokePoint>,
    val anchorOriginX: Float = 0f,
    val anchorOriginY: Float = 0f,
    val initialRadiusX: Float = 0f,
    val initialRadiusY: Float = 0f,
    val hapticCue: HapticCue = HapticCue.SHAPE_SNAP,
)

/**
 * Deterministic, 100% offline geometric classifier (< 5ms) supporting:
 * Line (with 0°/45°/90° ±5° snap), Arrow, Circle, Ellipse, Triangle, Rectangle/Square (RDP), and Circular Arc,
 * plus live resize/rotate adjustment while the stylus remains pressed before ACTION_UP.
 */
object ShapeSnapClassifier {

    fun classify(
        points: List<StrokePoint>,
        minArcLengthWorld: Float = 24f,
        closeDistanceFloorWorld: Float = 40f,
    ): ShapeSnapResult? {
        if (points.size < 8) return null
        val perimeter = computePathLength(points)
        if (perimeter < minArcLengthWorld) return null

        val start = points.first()
        val end = points.last()
        val box = BoundingBox.fromPoints(points)
        val diag = hypot(box.width, box.height)
        if (diag < minArcLengthWorld * 0.6f) return null

        val endpointDist = hypot(end.x - start.x, end.y - start.y)
        val isClosed = endpointDist <= maxOf(perimeter * 0.25f, closeDistanceFloorWorld) &&
            perimeter > endpointDist * 2.1f

        if (!isClosed) {
            // 1. Check Arrow (straight shaft + short arrowhead turnbacks at the end)
            detectArrow(points)?.let { return it }

            // 2. Straight Line (maxPerpDev / chordLength < 0.08) + optional 0°/45°/90° snap (±5°)
            val chordLen = endpointDist.coerceAtLeast(1f)
            val maxDev = maxPerpendicularDistance(points, start, end)
            if (maxDev / chordLen < 0.08f) {
                val snappedEnd = snapLineEndpointAngle(start, end)
                return ShapeSnapResult(
                    kind = RecognizedShapeKind.LINE,
                    snappedPoints = listOf(start, snappedEnd),
                    anchorOriginX = start.x,
                    anchorOriginY = start.y,
                )
            }

            // 3. Open Circular Arc (consistent radius around fitted circle center)
            detectCircularArc(points)?.let { return it }
            return null
        }

        // Closed shape analysis: RDP polygon vs Circle/Ellipse
        val simplified = ramerDouglasPeucker(points, epsilon = (perimeter * 0.04f).coerceAtLeast(4f))
        val vertices = extractDistinctClosedVertices(simplified, mergeDist = (perimeter * 0.08f).coerceAtLeast(10f))

        // Circle / Ellipse radial uniformity test
        val cx = box.centerX
        val cy = box.centerY
        val rx = (box.width * 0.5f).coerceAtLeast(1f)
        val ry = (box.height * 0.5f).coerceAtLeast(1f)
        val normRadii = points.map { hypot((it.x - cx) / rx, (it.y - cy) / ry) }
        val meanR = normRadii.average().toFloat().coerceAtLeast(0.01f)
        val variance = normRadii.map { (it - meanR) * (it - meanR) }.average().toFloat()
        val radialStdRatio = sqrt(variance) / meanR

        // Check crisp 3-vertex Triangle first (a triangle can never have low radialStdRatio, and RDP nails it)
        if (vertices.size == 3 && radialStdRatio >= 0.12f) {
            val triPts = listOf(vertices[0], vertices[1], vertices[2], vertices[0])
            return ShapeSnapResult(
                kind = RecognizedShapeKind.TRIANGLE,
                snappedPoints = triPts,
                anchorOriginX = cx,
                anchorOriginY = cy,
                initialRadiusX = rx,
                initialRadiusY = ry,
            )
        }

        // Check 4-vertex Rectangle / Square (angles near 90° ± 15°; force exact 90° corners, snap to SQUARE if diff < 12%)
        if (vertices.size == 4 && areCornerAnglesNearRightAngle(vertices, toleranceDeg = 18f)) {
            val w = box.width.coerceAtLeast(1f)
            val h = box.height.coerceAtLeast(1f)
            val isSquare = abs(w - h) / max(w, h) < 0.12f
            val halfW = if (isSquare) (w + h) * 0.25f else w * 0.5f
            val halfH = if (isSquare) halfW else h * 0.5f

            val rectPts = listOf(
                start.copy(x = cx - halfW, y = cy - halfH),
                start.copy(x = cx + halfW, y = cy - halfH),
                start.copy(x = cx + halfW, y = cy + halfH),
                start.copy(x = cx - halfW, y = cy + halfH),
                start.copy(x = cx - halfW, y = cy - halfH),
            )
            return ShapeSnapResult(
                kind = if (isSquare) RecognizedShapeKind.SQUARE else RecognizedShapeKind.RECTANGLE,
                snappedPoints = rectPts,
                anchorOriginX = cx,
                anchorOriginY = cy,
                initialRadiusX = halfW,
                initialRadiusY = halfH,
            )
        }

        // Circle vs Ellipse (radialStdDev / meanRadius < 0.18)
        if (radialStdRatio < 0.18f) {
            val aspect = rx / ry
            val isCircle = aspect in 0.82f..1.18f
            val finalRx = if (isCircle) (rx + ry) * 0.5f else rx
            val finalRy = if (isCircle) finalRx else ry
            return ShapeSnapResult(
                kind = if (isCircle) RecognizedShapeKind.CIRCLE else RecognizedShapeKind.ELLIPSE,
                snappedPoints = sampleEllipse(cx, cy, finalRx, finalRy, start),
                anchorOriginX = cx,
                anchorOriginY = cy,
                initialRadiusX = finalRx,
                initialRadiusY = finalRy,
            )
        }

        // Fallback for slightly messy 4-sided closed box -> crisp 90° rectangle/square
        if (vertices.size in 4..5) {
            val w = box.width.coerceAtLeast(1f)
            val h = box.height.coerceAtLeast(1f)
            val isSquare = abs(w - h) / max(w, h) < 0.12f
            val halfW = if (isSquare) (w + h) * 0.25f else w * 0.5f
            val halfH = if (isSquare) halfW else h * 0.5f
            val rectPts = listOf(
                start.copy(x = cx - halfW, y = cy - halfH),
                start.copy(x = cx + halfW, y = cy - halfH),
                start.copy(x = cx + halfW, y = cy + halfH),
                start.copy(x = cx - halfW, y = cy + halfH),
                start.copy(x = cx - halfW, y = cy - halfH),
            )
            return ShapeSnapResult(
                kind = if (isSquare) RecognizedShapeKind.SQUARE else RecognizedShapeKind.RECTANGLE,
                snappedPoints = rectPts,
                anchorOriginX = cx,
                anchorOriginY = cy,
                initialRadiusX = halfW,
                initialRadiusY = halfH,
            )
        }

        return null
    }

    /**
     * Live interactive resize/rotate while the stylus stays down after a 450ms hold snap
     * (Apple Notes / Procreate style live adjustment before lifting the pen).
     */
    fun adjustLiveShape(
        snapped: ShapeSnapResult,
        dragWorldX: Float,
        dragWorldY: Float,
    ): ShapeSnapResult {
        val tpl = snapped.snappedPoints.firstOrNull() ?: return snapped
        return when (snapped.kind) {
            RecognizedShapeKind.LINE -> {
                val start = tpl.copy(x = snapped.anchorOriginX, y = snapped.anchorOriginY)
                val rawEnd = tpl.copy(x = dragWorldX, y = dragWorldY)
                snapped.copy(snappedPoints = listOf(start, snapLineEndpointAngle(start, rawEnd)))
            }

            RecognizedShapeKind.ARROW -> {
                val start = tpl.copy(x = snapped.anchorOriginX, y = snapped.anchorOriginY)
                val tip = tpl.copy(x = dragWorldX, y = dragWorldY)
                snapped.copy(snappedPoints = buildArrowPoints(start, tip))
            }

            RecognizedShapeKind.CIRCLE -> {
                val r = hypot(dragWorldX - snapped.anchorOriginX, dragWorldY - snapped.anchorOriginY).coerceAtLeast(10f)
                snapped.copy(
                    snappedPoints = sampleEllipse(snapped.anchorOriginX, snapped.anchorOriginY, r, r, tpl),
                    initialRadiusX = r,
                    initialRadiusY = r,
                )
            }

            RecognizedShapeKind.ELLIPSE -> {
                val rx = abs(dragWorldX - snapped.anchorOriginX).coerceAtLeast(12f)
                val ry = abs(dragWorldY - snapped.anchorOriginY).coerceAtLeast(12f)
                snapped.copy(
                    snappedPoints = sampleEllipse(snapped.anchorOriginX, snapped.anchorOriginY, rx, ry, tpl),
                    initialRadiusX = rx,
                    initialRadiusY = ry,
                )
            }

            RecognizedShapeKind.RECTANGLE, RecognizedShapeKind.SQUARE -> {
                val rawRx = abs(dragWorldX - snapped.anchorOriginX).coerceAtLeast(12f)
                val rawRy = abs(dragWorldY - snapped.anchorOriginY).coerceAtLeast(12f)
                val isSquare = snapped.kind == RecognizedShapeKind.SQUARE
                val rx = if (isSquare) max(rawRx, rawRy) else rawRx
                val ry = if (isSquare) rx else rawRy
                val cx = snapped.anchorOriginX
                val cy = snapped.anchorOriginY
                snapped.copy(
                    snappedPoints = listOf(
                        tpl.copy(x = cx - rx, y = cy - ry),
                        tpl.copy(x = cx + rx, y = cy - ry),
                        tpl.copy(x = cx + rx, y = cy + ry),
                        tpl.copy(x = cx - rx, y = cy + ry),
                        tpl.copy(x = cx - rx, y = cy - ry),
                    ),
                )
            }

            RecognizedShapeKind.POLYGON -> snapped

            RecognizedShapeKind.TRIANGLE -> {
                val r = hypot(dragWorldX - snapped.anchorOriginX, dragWorldY - snapped.anchorOriginY).coerceAtLeast(16f)
                val baseAngle = atan2((dragWorldY - snapped.anchorOriginY).toDouble(), (dragWorldX - snapped.anchorOriginX).toDouble())
                val pts = (0..2).map { k ->
                    val a = baseAngle + k * (2.0 * PI / 3.0)
                    tpl.copy(
                        x = snapped.anchorOriginX + cos(a).toFloat() * r,
                        y = snapped.anchorOriginY + sin(a).toFloat() * r,
                    )
                }
                snapped.copy(snappedPoints = pts + pts.first())
            }

            RecognizedShapeKind.ARC -> snapped
        }
    }

    private fun snapLineEndpointAngle(start: StrokePoint, end: StrokePoint): StrokePoint {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val len = hypot(dx, dy)
        if (len < 1f) return end
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val snapTargets = listOf(-180f, -135f, -90f, -45f, 0f, 45f, 90f, 135f, 180f)
        for (target in snapTargets) {
            if (abs(deg - target) <= 5f) {
                val rad = Math.toRadians(target.toDouble())
                return end.copy(
                    x = start.x + cos(rad).toFloat() * len,
                    y = start.y + sin(rad).toFloat() * len,
                )
            }
        }
        return end
    }

    private fun detectArrow(points: List<StrokePoint>): ShapeSnapResult? {
        if (points.size < 12) return null
        val splitIdx = (points.size * 0.65f).toInt().coerceIn(4, points.size - 4)
        val shaft = points.subList(0, splitIdx)
        val tail = points.subList(splitIdx - 1, points.size)
        val shaftLen = hypot(shaft.last().x - shaft.first().x, shaft.last().y - shaft.first().y)
        if (shaftLen < 40f) return null
        val shaftDev = maxPerpendicularDistance(shaft, shaft.first(), shaft.last())
        if (shaftDev / shaftLen > 0.08f) return null

        // Check if tail reverses sharply (arrowhead wing)
        val tip = shaft.last()
        val back = tail.last()
        val wingDist = hypot(back.x - tip.x, back.y - tip.y)
        if (wingDist in (shaftLen * 0.08f)..(shaftLen * 0.45f)) {
            val ux = (tip.x - shaft.first().x) / shaftLen
            val uy = (tip.y - shaft.first().y) / shaftLen
            val wx = (back.x - tip.x) / wingDist
            val wy = (back.y - tip.y) / wingDist
            val dot = ux * wx + uy * wy // negative dot means reversing backward like an arrowhead!
            if (dot < -0.35f) {
                return ShapeSnapResult(
                    kind = RecognizedShapeKind.ARROW,
                    snappedPoints = buildArrowPoints(shaft.first(), tip),
                    anchorOriginX = shaft.first().x,
                    anchorOriginY = shaft.first().y,
                )
            }
        }
        return null
    }

    private fun buildArrowPoints(start: StrokePoint, tip: StrokePoint): List<StrokePoint> {
        val len = hypot(tip.x - start.x, tip.y - start.y).coerceAtLeast(1f)
        val headLen = (len * 0.2f).coerceIn(14f, 34f)
        val angle = atan2((tip.y - start.y).toDouble(), (tip.x - start.x).toDouble())
        val leftAngle = angle + Math.toRadians(150.0)
        val rightAngle = angle - Math.toRadians(150.0)
        val leftWing = tip.copy(
            x = tip.x + cos(leftAngle).toFloat() * headLen,
            y = tip.y + sin(leftAngle).toFloat() * headLen,
        )
        val rightWing = tip.copy(
            x = tip.x + cos(rightAngle).toFloat() * headLen,
            y = tip.y + sin(rightAngle).toFloat() * headLen,
        )
        return listOf(start, tip, leftWing, tip, rightWing)
    }

    private fun detectCircularArc(points: List<StrokePoint>): ShapeSnapResult? {
        val a = points.first()
        val b = points[points.size / 2]
        val c = points.last()
        val d = 2f * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
        if (abs(d) < 1e-3f) return null

        val aSq = a.x * a.x + a.y * a.y
        val bSq = b.x * b.x + b.y * b.y
        val cSq = c.x * c.x + c.y * c.y
        val ux = (aSq * (b.y - c.y) + bSq * (c.y - a.y) + cSq * (a.y - b.y)) / d
        val uy = (aSq * (c.x - b.x) + bSq * (a.x - c.x) + cSq * (b.x - a.x)) / d
        val radius = hypot(a.x - ux, a.y - uy)
        if (!radius.isFinite() || radius < 20f || radius > 5000f) return null

        val meanErr = points.map { abs(hypot(it.x - ux, it.y - uy) - radius) / radius }.average().toFloat()
        if (meanErr > 0.10f) return null

        val startA = atan2((a.y - uy).toDouble(), (a.x - ux).toDouble())
        val midA = atan2((b.y - uy).toDouble(), (b.x - ux).toDouble())
        val endA = atan2((c.y - uy).toDouble(), (c.x - ux).toDouble())
        var sweep = endA - startA
        while (sweep > PI) sweep -= 2 * PI
        while (sweep < -PI) sweep += 2 * PI
        // Ensure arc goes through midpoint side
        var midDelta = midA - startA
        while (midDelta > PI) midDelta -= 2 * PI
        while (midDelta < -PI) midDelta += 2 * PI
        if (midDelta * sweep < 0) {
            sweep = if (sweep > 0) sweep - 2 * PI else sweep + 2 * PI
        }

        val steps = 32
        val arcPts = (0..steps).map { i ->
            val theta = startA + sweep * (i.toDouble() / steps)
            a.copy(
                x = ux + cos(theta).toFloat() * radius,
                y = uy + sin(theta).toFloat() * radius,
                dt = i * 4L,
            )
        }
        return ShapeSnapResult(
            kind = RecognizedShapeKind.ARC,
            snappedPoints = arcPts,
            anchorOriginX = ux,
            anchorOriginY = uy,
            initialRadiusX = radius,
            initialRadiusY = radius,
        )
    }

    internal fun ramerDouglasPeucker(points: List<StrokePoint>, epsilon: Float): List<StrokePoint> {
        if (points.size <= 2) return points
        var maxDist = 0f
        var index = 0
        val start = points.first()
        val end = points.last()
        for (i in 1 until points.size - 1) {
            val d = pointToSegmentDistance(points[i], start, end)
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = ramerDouglasPeucker(points.subList(0, index + 1), epsilon)
            val right = ramerDouglasPeucker(points.subList(index, points.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    private fun extractDistinctClosedVertices(
        simplified: List<StrokePoint>,
        mergeDist: Float,
    ): List<StrokePoint> {
        val verts = mutableListOf<StrokePoint>()
        for (pt in simplified) {
            if (verts.isEmpty() || hypot(pt.x - verts.last().x, pt.y - verts.last().y) > mergeDist) {
                verts += pt
            }
        }
        if (verts.size > 2 && hypot(verts.first().x - verts.last().x, verts.first().y - verts.last().y) <= mergeDist * 1.3f) {
            verts.removeAt(verts.lastIndex)
        }
        return verts
    }

    private fun areCornerAnglesNearRightAngle(vertices: List<StrokePoint>, toleranceDeg: Float): Boolean {
        if (vertices.size != 4) return false
        for (i in 0 until 4) {
            val prev = vertices[(i + 3) % 4]
            val curr = vertices[i]
            val next = vertices[(i + 1) % 4]
            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val l1 = hypot(v1x, v1y).coerceAtLeast(1e-3f)
            val l2 = hypot(v2x, v2y).coerceAtLeast(1e-3f)
            val cosTheta = ((v1x * v2x + v1y * v2y) / (l1 * l2)).coerceIn(-1f, 1f)
            val deg = Math.toDegrees(acos(cosTheta.toDouble())).toFloat()
            if (abs(deg - 90f) > toleranceDeg) return false
        }
        return true
    }

    private fun computePathLength(points: List<StrokePoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    private fun pointToSegmentDistance(p: StrokePoint, a: StrokePoint, b: StrokePoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6f) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private fun maxPerpendicularDistance(points: List<StrokePoint>, a: StrokePoint, b: StrokePoint): Float {
        val len = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(1f)
        var maxD = 0f
        for (p in points) {
            val num = abs((b.y - a.y) * p.x - (b.x - a.x) * p.y + b.x * a.y - b.y * a.x)
            val d = num / len
            if (d > maxD) maxD = d
        }
        return maxD
    }

    private fun sampleEllipse(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        template: StrokePoint,
        segments: Int = 56,
    ): List<StrokePoint> = (0..segments).map { i ->
        val theta = (2.0 * PI * i) / segments
        template.copy(
            x = cx + cos(theta).toFloat() * rx,
            y = cy + sin(theta).toFloat() * ry,
            dt = i * 4L,
        )
    }
}

/**
 * Pure-logic Hold Detector with 14dp micro-tremor jitter tolerance and 450ms hold timer.
 * Does NOT reset on sub-14dp stylus tremor and fires naturally when stylus is completely stationary!
 */
class ShapeHoldDetector(
    private val jitterTolerancePx: Float,
    private val minArcLengthPx: Float,
    val holdDelayMs: Long = 450L,
    private val scheduleTimer: (delayMs: Long, onFire: () -> Unit) -> Unit,
    private val cancelTimer: () -> Unit,
) {
    private var anchorScreenX: Float = 0f
    private var anchorScreenY: Float = 0f
    private var lastScreenX: Float = 0f
    private var lastScreenY: Float = 0f
    private var accumulatedScreenArcPx: Float = 0f
    private var sampleCount: Int = 0
    private var active: Boolean = false
    private var snappedAlready: Boolean = false

    fun onDown(screenX: Float, screenY: Float, onHoldTriggered: () -> Unit) {
        cancelTimer()
        active = true
        snappedAlready = false
        anchorScreenX = screenX
        anchorScreenY = screenY
        lastScreenX = screenX
        lastScreenY = screenY
        accumulatedScreenArcPx = 0f
        sampleCount = 1
        armTimer(onHoldTriggered)
    }

    fun onMove(screenX: Float, screenY: Float, onHoldTriggered: () -> Unit) {
        if (!active || snappedAlready) return
        accumulatedScreenArcPx += hypot(screenX - lastScreenX, screenY - lastScreenY)
        lastScreenX = screenX
        lastScreenY = screenY
        sampleCount += 1

        // Reset timer ONLY when stylus moves beyond 14dp jitter tolerance!
        val driftFromAnchor = hypot(screenX - anchorScreenX, screenY - anchorScreenY)
        if (driftFromAnchor > jitterTolerancePx) {
            anchorScreenX = screenX
            anchorScreenY = screenY
            armTimer(onHoldTriggered)
        }
    }

    fun onUpOrCancel() {
        active = false
        snappedAlready = false
        cancelTimer()
    }

    private fun armTimer(onHoldTriggered: () -> Unit) {
        cancelTimer()
        scheduleTimer(holdDelayMs) {
            if (active && !snappedAlready && sampleCount >= 8 && accumulatedScreenArcPx >= minArcLengthPx) {
                snappedAlready = true
                onHoldTriggered()
            }
        }
    }
}

/**
 * Backward-compatible facade preserving Scribble-to-Erase and delegating to [ShapeSnapClassifier].
 */
object ShapeSnapRecognizer {
    /**
     * Strict Scribble-to-Erase heuristic (ONLY permitted in NOTEBOOK mode on writing pens when explicitly enabled):
     * - >= 4 sharp horizontal direction reversals
     * - Total duration <= 600ms
     * - Total height <= [maxHeightWorld] (~45dp) so tall shading/hatching never triggers deletion
     * - Dense horizontal zig-zag ratio >= 2.8x bounding diagonal
     */
    fun isScribbleToErase(
        points: List<StrokePoint>,
        maxDurationMs: Long = 600L,
        maxHeightWorld: Float = 90f,
    ): Boolean {
        if (points.size < 10) return false
        val durationMs = (points.last().dt - points.first().dt).coerceAtLeast(0L)
        if (durationMs > maxDurationMs) return false

        val box = BoundingBox.fromPoints(points)
        if (box.height > maxHeightWorld) return false

        var directionReversals = 0
        var prevDx = 0f
        var pathLen = 0f

        for (i in 1 until points.size) {
            val dx = points[i].x - points[i - 1].x
            val dy = points[i].y - points[i - 1].y
            pathLen += hypot(dx, dy)
            if (abs(dx) > 4f) {
                if (prevDx != 0f && (dx * prevDx < 0f)) {
                    directionReversals += 1
                }
                prevDx = dx
            }
        }
        val diag = hypot(box.width, box.height).coerceAtLeast(1f)
        return directionReversals >= 4 && (pathLen / diag) >= 2.8f
    }

    /**
     * Returns true if [targetBox] overlaps at least 50% of its area with [scribbleBox].
     */
    fun overlapsMoreThanHalf(targetBox: BoundingBox, scribbleBox: BoundingBox): Boolean {
        val ix0 = max(targetBox.minX, scribbleBox.minX)
        val iy0 = max(targetBox.minY, scribbleBox.minY)
        val ix1 = min(targetBox.maxX, scribbleBox.maxX)
        val iy1 = min(targetBox.maxY, scribbleBox.maxY)
        if (ix1 <= ix0 || iy1 <= iy0) return false
        val interArea = (ix1 - ix0) * (iy1 - iy0)
        val targetArea = targetBox.area.coerceAtLeast(1f)
        return (interArea / targetArea) >= 0.50f
    }

    fun recognizeAndSnap(points: List<StrokePoint>): ShapeSnapResult? =
        ShapeSnapClassifier.classify(points)
}
