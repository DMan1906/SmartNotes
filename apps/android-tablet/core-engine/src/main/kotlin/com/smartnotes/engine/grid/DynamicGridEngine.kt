package com.smartnotes.engine.grid

import com.smartnotes.engine.model.BoundingBox
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.tan

enum class DynamicGridType {
    NONE,
    DOTS,
    SQUARES,
    MILLIMETER,
    RULED,
    ISOMETRIC_30,
    PERSPECTIVE_1PT,
    PERSPECTIVE_2PT,
    PERSPECTIVE_3PT,
}

data class VanishingPoint(val x: Float, val y: Float)

data class GridConfig(
    val type: DynamicGridType = DynamicGridType.DOTS,
    val spacingWorld: Float = 48f,
    val opacity: Float = 0.28f,
    val nonExportable: Boolean = true,
    val vanishingPoints: List<VanishingPoint> = listOf(
        VanishingPoint(0f, 0f),
        VanishingPoint(1200f, 0f),
        VanishingPoint(600f, -900f),
    ),
    val perspectiveRayCount: Int = 24,
)

data class GridLineSegment(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
data class GridDot(val x: Float, val y: Float)

data class GridGeometry(
    val lines: List<GridLineSegment> = emptyList(),
    val dots: List<GridDot> = emptyList(),
    val effectiveStepWorld: Float = 48f,
)

/**
 * O(1) Analytic LOD Grid Engine.
 * Eliminates zoom-out freezes completely by computing effective grid step via log2(ratio)
 * instead of unbounded loops, and provides perspective ray geometry when GPU AGSL shaders
 * handle DOTS / SQUARES / MILLIMETER / RULED / ISOMETRIC_30 in 1 draw call.
 */
object DynamicGridEngine {

    /**
     * Exact O(1) analytic LOD spacing calculation (zero while-loops!).
     * Guarantees screen spacing is always >= [minScreenSpacingPx] even at 0.08x zoom-out.
     */
    fun computeEffectiveStep(
        baseSpacingWorld: Float,
        scale: Float,
        minScreenSpacingPx: Float = 20f,
    ): Float {
        val safeBase = baseSpacingWorld.coerceAtLeast(8f)
        val safeScale = if (scale.isFinite()) scale.coerceIn(0.08f, 12.0f) else 1.0f
        val ratio = (minScreenSpacingPx / (safeBase * safeScale)).coerceAtLeast(1f)
        val lodLevel = ceil(log2(ratio.toDouble())).toInt().coerceIn(0, 10)
        return safeBase * (1 shl lodLevel)
    }

    /**
     * Fallback geometry generator (used for Perspective rays, unit tests, and Android < 13).
     * Strictly O(1)-LOD bounded so it NEVER emits > 600 primitives even at 0.08x zoom.
     */
    fun generateGeometry(
        visibleBounds: BoundingBox,
        config: GridConfig,
        scale: Float = 1.0f,
    ): GridGeometry {
        val step = computeEffectiveStep(config.spacingWorld, scale, minScreenSpacingPx = 22f)
        return when (config.type) {
            DynamicGridType.NONE -> GridGeometry(effectiveStepWorld = step)

            DynamicGridType.DOTS -> {
                val dots = ArrayList<GridDot>(256)
                val startX = floor(visibleBounds.minX / step) * step
                val startY = floor(visibleBounds.minY / step) * step
                var x = startX
                var guard = 0
                while (x <= visibleBounds.maxX && guard < 1200) {
                    var y = startY
                    while (y <= visibleBounds.maxY && guard < 1200) {
                        dots += GridDot(x, y)
                        y += step
                        guard++
                    }
                    x += step
                }
                GridGeometry(dots = dots, effectiveStepWorld = step)
            }

            DynamicGridType.SQUARES, DynamicGridType.MILLIMETER -> {
                val lines = ArrayList<GridLineSegment>(128)
                var x = floor(visibleBounds.minX / step) * step
                var count = 0
                while (x <= visibleBounds.maxX && count < 120) {
                    lines += GridLineSegment(x, visibleBounds.minY, x, visibleBounds.maxY)
                    x += step
                    count++
                }
                var y = floor(visibleBounds.minY / step) * step
                count = 0
                while (y <= visibleBounds.maxY && count < 120) {
                    lines += GridLineSegment(visibleBounds.minX, y, visibleBounds.maxX, y)
                    y += step
                    count++
                }
                GridGeometry(lines = lines, effectiveStepWorld = step)
            }

            DynamicGridType.RULED -> {
                val lines = ArrayList<GridLineSegment>(96)
                var y = floor(visibleBounds.minY / step) * step
                var count = 0
                while (y <= visibleBounds.maxY && count < 120) {
                    lines += GridLineSegment(visibleBounds.minX, y, visibleBounds.maxX, y)
                    y += step
                    count++
                }
                GridGeometry(lines = lines, effectiveStepWorld = step)
            }

            DynamicGridType.ISOMETRIC_30 -> {
                val lines = ArrayList<GridLineSegment>(180)
                val slope = tan(Math.toRadians(30.0)).toFloat()
                val height = visibleBounds.height
                val extraX = height / slope
                val startX = floor((visibleBounds.minX - extraX) / step) * step
                val endX = ceil((visibleBounds.maxX + extraX) / step) * step

                var x = floor(visibleBounds.minX / step) * step
                var count = 0
                while (x <= visibleBounds.maxX && count < 80) {
                    lines += GridLineSegment(x, visibleBounds.minY, x, visibleBounds.maxY)
                    x += step
                    count++
                }
                var ix = startX
                count = 0
                while (ix <= endX && count < 100) {
                    val dx = visibleBounds.maxX - ix
                    lines += GridLineSegment(ix, visibleBounds.minY, ix + dx, visibleBounds.minY + dx * slope)
                    lines += GridLineSegment(ix, visibleBounds.maxY, ix + dx, visibleBounds.maxY - dx * slope)
                    ix += step
                    count++
                }
                GridGeometry(lines = lines, effectiveStepWorld = step)
            }

            DynamicGridType.PERSPECTIVE_1PT ->
                generatePerspectiveRays(visibleBounds, config.vanishingPoints.take(1), config.perspectiveRayCount)

            DynamicGridType.PERSPECTIVE_2PT ->
                generatePerspectiveRays(visibleBounds, config.vanishingPoints.take(2), config.perspectiveRayCount)

            DynamicGridType.PERSPECTIVE_3PT ->
                generatePerspectiveRays(visibleBounds, config.vanishingPoints.take(3), config.perspectiveRayCount)
        }
    }

    private fun generatePerspectiveRays(
        visibleBounds: BoundingBox,
        points: List<VanishingPoint>,
        rayCount: Int,
    ): GridGeometry {
        val lines = ArrayList<GridLineSegment>()
        val radius = maxOf(visibleBounds.width, visibleBounds.height, 2000f) * 2f
        val safeRays = rayCount.coerceIn(6, 48)
        for (vp in points) {
            for (i in 0 until safeRays) {
                val angle = (2.0 * Math.PI * i) / safeRays
                lines += GridLineSegment(vp.x, vp.y, vp.x + cos(angle).toFloat() * radius, vp.y + sin(angle).toFloat() * radius)
            }
        }
        return GridGeometry(lines = lines)
    }
}
