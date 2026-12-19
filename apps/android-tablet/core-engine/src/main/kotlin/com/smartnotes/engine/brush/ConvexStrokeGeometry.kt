package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A strictly convex tangent quad + end-circle connecting two consecutive variable-width circles
 * `(x0, y0, r0) -> (x1, y1, r1)`. Guaranteed zero self-intersection and zero bowtie twist!
 */
data class ConvexCapsuleSegment(
    val x0: Float,
    val y0: Float,
    val r0: Float,
    val x1: Float,
    val y1: Float,
    val r1: Float,
    val hasQuad: Boolean,
    val q0x: Float,
    val q0y: Float,
    val q1x: Float,
    val q1y: Float,
    val q2x: Float,
    val q2y: Float,
    val q3x: Float,
    val q3y: Float,
)

/**
 * A strictly convex polygon (3..8 CCW vertices) formed by the 2D convex hull of a rotated chisel nib
 * swept from `p0` to `p1`. Used for Highlighter, Alcohol Marker Chisel, and Flat Italic Calligraphy.
 */
data class ConvexPolygonSegment(
    val xs: FloatArray,
    val ys: FloatArray,
    val count: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ConvexPolygonSegment) return false
        return count == other.count && xs.contentEquals(other.xs) && ys.contentEquals(other.ys)
    }

    override fun hashCode(): Int {
        var result = xs.contentHashCode()
        result = 31 * result + ys.contentHashCode()
        result = 31 * result + count
        return result
    }
}

/**
 * Industry-standard Convex Stroke Geometry builder (Apple PencilKit / Jetpack Ink / Concepts model).
 *
 * Completely eliminates naive single-contour left/right ribbon polygons and `PathFillType.EvenOdd`
 * self-intersection artifacts (transparent holes & bowtie twists on tight curves / loops).
 *
 * Every emitted primitive is mathematically guaranteed strictly convex and consistently wound (CCW).
 */
object ConvexStrokeGeometry {

    fun isChiselTool(tool: BrushTool): Boolean =
        tool == BrushTool.HIGHLIGHTER ||
            tool == BrushTool.ALCOHOL_MARKER ||
            tool == BrushTool.FLAT_ITALIC_NIB

    /**
     * Evaluates per-point half-width radius for variable-width strokes from pressure, velocity,
     * start/end taper, and optional calligraphic nib orientation.
     */
    fun computeSampleRadii(
        points: List<StrokePoint>,
        baseWidth: Float,
        params: StrokeBrushParams,
        tool: BrushTool,
    ): FloatArray {
        val n = points.size
        val radii = FloatArray(n)
        if (n == 0) return radii

        val sens = params.pressureSensitivity.coerceIn(0f, 1f)
        val fixedAngleRad = Math.toRadians(params.tipAngleDeg.toDouble()).toFloat()

        for (i in 0 until n) {
            val p = points[i]
            val prev = points[(i - 1).coerceAtLeast(0)]
            val next = points[(i + 1).coerceAtMost(n - 1)]
            val tx = next.x - prev.x
            val ty = next.y - prev.y

            val progress = if (n > 1) i.toFloat() / (n - 1).toFloat() else 0.5f
            val startTaper = if (params.taperStart > 0.01f && progress < 0.22f) {
                val u = (progress / 0.22f).coerceIn(0f, 1f)
                (1f - params.taperStart) + params.taperStart * u
            } else {
                1f
            }
            val endTaper = if (params.taperEnd > 0.01f && progress > 0.72f) {
                val u = ((1f - progress) / 0.28f).coerceIn(0f, 1f)
                (1f - params.taperEnd) + params.taperEnd * u
            } else {
                1f
            }

            val dtMs = (p.dt - prev.dt).coerceAtLeast(1L).toFloat()
            val speed = hypot(p.x - prev.x, p.y - prev.y) / dtMs
            val speedMod = 1.0f - (speed * 0.045f).coerceIn(0f, 0.28f) * sens

            val pVal = p.p.coerceIn(0.05f, 1f)
            val pressureFactor = when (tool) {
                BrushTool.INKING_GPEN, BrushTool.BRUSH_LETTERING ->
                    (1f - sens) + sens * (0.14f + 1.44f * pVal * pVal)
                BrushTool.FOUNTAIN_PEN, BrushTool.CALLIGRAPHY_PEN -> {
                    val nibAngle = if (abs(p.rot) > 0.01f) p.rot else fixedAngleRad
                    val strokeAngle = atan2(ty.toDouble(), tx.toDouble()).toFloat()
                    val crossFactor = 0.30f + 0.70f * abs(sin(strokeAngle - nibAngle))
                    val tipScale = 0.65f + (params.tipSize / 12f).coerceIn(0f, 0.85f)
                    ((1f - sens) + sens * (0.28f + 1.12f * pVal)) * crossFactor * tipScale
                }
                BrushTool.FLAT_ITALIC_NIB -> {
                    val tipScale = 0.75f + (params.tipSize / 16f).coerceIn(0f, 0.65f)
                    ((1f - sens) + sens * (0.55f + 0.55f * pVal)) * tipScale
                }
                BrushTool.HIGHLIGHTER, BrushTool.ALCOHOL_MARKER -> {
                    1.0f
                }
                BrushTool.ALCOHOL_BRUSH_MARKER -> {
                    (1f - sens) + sens * (0.35f + 1.10f * pVal)
                }
                else -> (1f - sens) + sens * (0.55f + 0.65f * pVal)
            }

            radii[i] = (baseWidth * 0.5f * pressureFactor * startTaper * endTaper * speedMod).coerceAtLeast(0.5f)
        }
        return radii
    }

    /**
     * Computes a single exact outer-tangent convex capsule between circle `(x0, y0, r0)` and `(x1, y1, r1)`.
     */
    fun buildCapsule(
        x0: Float,
        y0: Float,
        r0: Float,
        x1: Float,
        y1: Float,
        r1: Float,
    ): ConvexCapsuleSegment {
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        val dr = r0 - r1
        if (dist <= abs(dr) + 1e-4f || dist < 1e-4f) {
            return ConvexCapsuleSegment(
                x0 = x0, y0 = y0, r0 = r0,
                x1 = x1, y1 = y1, r1 = r1,
                hasQuad = false,
                q0x = 0f, q0y = 0f, q1x = 0f, q1y = 0f,
                q2x = 0f, q2y = 0f, q3x = 0f, q3y = 0f,
            )
        }

        val ux = dx / dist
        val uy = dy / dist
        val nx = -uy
        val ny = ux

        val cosAlpha = (dr / dist).coerceIn(-0.9999f, 0.9999f)
        val sinAlpha = sqrt((1f - cosAlpha * cosAlpha).coerceAtLeast(0f))

        // Left & right outer tangent unit normals
        val lx = ux * cosAlpha + nx * sinAlpha
        val ly = uy * cosAlpha + ny * sinAlpha
        val rx = ux * cosAlpha - nx * sinAlpha
        val ry = uy * cosAlpha - ny * sinAlpha

        // CCW quad order: p0_right -> p1_right -> p1_left -> p0_left
        return ConvexCapsuleSegment(
            x0 = x0, y0 = y0, r0 = r0,
            x1 = x1, y1 = y1, r1 = r1,
            hasQuad = true,
            q0x = x0 + r0 * rx,
            q0y = y0 + r0 * ry,
            q1x = x1 + r1 * rx,
            q1y = y1 + r1 * ry,
            q2x = x1 + r1 * lx,
            q2y = y1 + r1 * ly,
            q3x = x0 + r0 * lx,
            q3y = y0 + r0 * ly,
        )
    }

    /**
     * Builds the full sequence of strictly convex capsule segments for a variable-width stroke.
     */
    fun buildCapsuleStrip(
        points: List<StrokePoint>,
        baseWidth: Float,
        params: StrokeBrushParams,
        tool: BrushTool,
    ): List<ConvexCapsuleSegment> {
        if (points.size < 2) return emptyList()
        val radii = computeSampleRadii(points, baseWidth, params, tool)
        val out = ArrayList<ConvexCapsuleSegment>(points.size - 1)
        for (i in 0 until points.lastIndex) {
            out += buildCapsule(
                x0 = points[i].x,
                y0 = points[i].y,
                r0 = radii[i],
                x1 = points[i + 1].x,
                y1 = points[i + 1].y,
                r1 = radii[i + 1],
            )
        }
        return out
    }

    /**
     * Builds the exact 2D convex hull (CCW) of a rotated chisel tip swept from `p0` to `p1`.
     * Zero bowties and zero self-intersections even under 180-degree direction reversals!
     */
    fun buildChiselSegmentHull(
        x0: Float,
        y0: Float,
        r0: Float,
        angle0Rad: Float,
        x1: Float,
        y1: Float,
        r1: Float,
        angle1Rad: Float,
        chiselAspect: Float = 0.22f,
    ): ConvexPolygonSegment {
        val minor0 = (r0 * chiselAspect).coerceAtLeast(1.1f)
        val minor1 = (r1 * chiselAspect).coerceAtLeast(1.1f)

        val c0 = cos(angle0Rad)
        val s0 = sin(angle0Rad)
        val c1 = cos(angle1Rad)
        val s1 = sin(angle1Rad)

        // 4 corners of rotated chisel rectangle at p0 + 4 corners at p1 = 8 points
        val ptsX = floatArrayOf(
            x0 + c0 * r0 - s0 * minor0,
            x0 + c0 * r0 + s0 * minor0,
            x0 - c0 * r0 + s0 * minor0,
            x0 - c0 * r0 - s0 * minor0,
            x1 + c1 * r1 - s1 * minor1,
            x1 + c1 * r1 + s1 * minor1,
            x1 - c1 * r1 + s1 * minor1,
            x1 - c1 * r1 - s1 * minor1,
        )
        val ptsY = floatArrayOf(
            y0 + s0 * r0 + c0 * minor0,
            y0 + s0 * r0 - c0 * minor0,
            y0 - s0 * r0 - c0 * minor0,
            y0 - s0 * r0 + c0 * minor0,
            y1 + s1 * r1 + c1 * minor1,
            y1 + s1 * r1 - c1 * minor1,
            y1 - s1 * r1 - c1 * minor1,
            y1 - s1 * r1 + c1 * minor1,
        )

        return computeConvexHull8(ptsX, ptsY)
    }

    /**
     * Builds the sequence of strictly convex chisel hull segments for Highlighter, Alcohol Marker, or Flat Italic Nib.
     */
    fun buildChiselStrip(
        points: List<StrokePoint>,
        baseWidth: Float,
        params: StrokeBrushParams,
        tool: BrushTool,
    ): List<ConvexPolygonSegment> {
        if (points.size < 2) return emptyList()
        val radii = computeSampleRadii(points, baseWidth, params, tool)
        val fixedAngleRad = Math.toRadians(params.tipAngleDeg.toDouble()).toFloat()
        val aspect = when (tool) {
            BrushTool.FLAT_ITALIC_NIB -> 0.18f
            BrushTool.HIGHLIGHTER -> 0.24f
            else -> 0.28f
        }
        val out = ArrayList<ConvexPolygonSegment>(points.size - 1)
        for (i in 0 until points.lastIndex) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val a0 = if (abs(p0.rot) > 0.01f) p0.rot else fixedAngleRad
            val a1 = if (abs(p1.rot) > 0.01f) p1.rot else fixedAngleRad
            out += buildChiselSegmentHull(
                x0 = p0.x, y0 = p0.y, r0 = radii[i], angle0Rad = a0,
                x1 = p1.x, y1 = p1.y, r1 = radii[i + 1], angle1Rad = a1,
                chiselAspect = aspect,
            )
        }
        return out
    }

    /**
     * Fast Andrew's Monotone Chain 2D Convex Hull over 8 input points (returns 3..8 strictly convex CCW vertices).
     */
    fun computeConvexHull8(inX: FloatArray, inY: FloatArray): ConvexPolygonSegment {
        val n = inX.size
        val order = IntArray(n) { it }
        // Insertion sort (tiny N=8, zero allocations beyond primitive arrays)
        for (i in 1 until n) {
            val key = order[i]
            val kx = inX[key]
            val ky = inY[key]
            var j = i - 1
            while (j >= 0) {
                val oj = order[j]
                val ox = inX[oj]
                val oy = inY[oj]
                if (ox > kx || (ox == kx && oy > ky)) {
                    order[j + 1] = oj
                    j--
                } else {
                    break
                }
            }
            order[j + 1] = key
        }

        val hullIdx = IntArray(n * 2)
        var k = 0

        // Lower hull
        for (i in 0 until n) {
            val idx = order[i]
            while (k >= 2 && cross(inX, inY, hullIdx[k - 2], hullIdx[k - 1], idx) <= 1e-4f) {
                k--
            }
            hullIdx[k++] = idx
        }
        // Upper hull
        val lowerCount = k + 1
        for (i in n - 2 downTo 0) {
            val idx = order[i]
            while (k >= lowerCount && cross(inX, inY, hullIdx[k - 2], hullIdx[k - 1], idx) <= 1e-4f) {
                k--
            }
            hullIdx[k++] = idx
        }

        val count = (k - 1).coerceAtLeast(0)
        val outX = FloatArray(count)
        val outY = FloatArray(count)
        for (i in 0 until count) {
            outX[i] = inX[hullIdx[i]]
            outY[i] = inY[hullIdx[i]]
        }
        return ConvexPolygonSegment(outX, outY, count)
    }

    /**
     * Mathematical invariant verifier: returns true iff the polygon `(xs, ys, count)` is strictly convex
     * with consistent winding (no reflex vertices, no bowtie crossovers).
     */
    fun isConvexPolygon(xs: FloatArray, ys: FloatArray, count: Int): Boolean {
        if (count < 3) return false
        var sign = 0
        for (i in 0 until count) {
            val a = i
            val b = (i + 1) % count
            val c = (i + 2) % count
            val cp = (xs[b] - xs[a]) * (ys[c] - ys[b]) - (ys[b] - ys[a]) * (xs[c] - xs[b])
            if (abs(cp) > 1e-3f) {
                val s = if (cp > 0f) 1 else -1
                if (sign == 0) {
                    sign = s
                } else if (sign != s) {
                    return false
                }
            }
        }
        return sign != 0
    }

    private fun cross(xs: FloatArray, ys: FloatArray, o: Int, a: Int, b: Int): Float =
        (xs[a] - xs[o]) * (ys[b] - ys[o]) - (ys[a] - ys[o]) * (xs[b] - xs[o])
}
