package com.smartnotes.engine.tools

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SymmetryMode(val labelRo: String) {
    OFF("Oprit"),
    VERTICAL("Vertical"),
    HORIZONTAL("Orizontal"),
    QUADRANT_4X("Cadran 4×"),
    RADIAL("Radial"),
    MANDALA_KALEIDOSCOPE("Mandala"),
}

data class SymmetryConfig(
    val mode: SymmetryMode = SymmetryMode.OFF,
    val centerX: Float = 0f,
    val centerY: Float = 0f,
    val radialAxes: Int = 6, // 4..16
)

enum class LiquifyMode(val labelRo: String) {
    PUSH("Împinge"),
    PINCH("Strânge"),
    EXPAND("Extinde"),
    TWIRL("Răsucește"),
}

enum class MeasurementUnit(val suffix: String, val mmPerUnit: Float) {
    MM("mm", 1f),
    CM("cm", 10f),
    INCH("in", 25.4f),
}

data class PrecisionGuidesState(
    val gridSnapEnabled: Boolean = false,
    val gridSnapStepWorld: Float = 32f,
    val orthoLockEnabled: Boolean = false,
    val isometric30LockEnabled: Boolean = false,
    val vertexSnapEnabled: Boolean = false,
    val compassVisible: Boolean = false,
    val compassCenterX: Float = 0f,
    val compassCenterY: Float = 0f,
    val compassRadiusWorld: Float = 140f,
    val protractorVisible: Boolean = false,
    val frenchCurveVisible: Boolean = false,
    val measurementUnit: MeasurementUnit = MeasurementUnit.MM,
    val scaleFactor: Float = 1.0f, // e.g. 1:1, 1:10, 1:50
    val floodFillTolerance: Float = 0.25f,
    val floodFillGapClosing: Boolean = true,
    val liquifyMode: LiquifyMode = LiquifyMode.PUSH,
    val liquifyRadius: Float = 64f,
    val liquifyStrength: Float = 0.55f,
    val referenceWindowVisible: Boolean = false,
)

/**
 * Generates mirrored / radially symmetric copies of strokes for Drawing mode Symmetry Guides.
 */
object SymmetryEngine {

    fun generateSymmetricStrokes(
        source: VectorStroke,
        config: SymmetryConfig,
    ): List<VectorStroke> {
        if (config.mode == SymmetryMode.OFF || source.points.isEmpty()) return listOf(source)
        val result = mutableListOf(source)
        val cx = config.centerX
        val cy = config.centerY

        fun makeCopy(tag: String, transform: (StrokePoint) -> StrokePoint): VectorStroke {
            val pts = source.points.map(transform)
            return source.copy(
                strokeId = "${source.strokeId}_sym_${tag}_${UUID.randomUUID().toString().take(4)}",
                bbox = BoundingBox.fromPoints(pts),
                points = pts,
            )
        }

        when (config.mode) {
            SymmetryMode.OFF -> Unit
            SymmetryMode.VERTICAL -> {
                result += makeCopy("v") { pt -> pt.copy(x = 2f * cx - pt.x, rot = -pt.rot) }
            }
            SymmetryMode.HORIZONTAL -> {
                result += makeCopy("h") { pt -> pt.copy(y = 2f * cy - pt.y, rot = -pt.rot) }
            }
            SymmetryMode.QUADRANT_4X -> {
                result += makeCopy("v") { pt -> pt.copy(x = 2f * cx - pt.x, rot = -pt.rot) }
                result += makeCopy("h") { pt -> pt.copy(y = 2f * cy - pt.y, rot = -pt.rot) }
                result += makeCopy("vh") { pt -> pt.copy(x = 2f * cx - pt.x, y = 2f * cy - pt.y) }
            }
            SymmetryMode.RADIAL, SymmetryMode.MANDALA_KALEIDOSCOPE -> {
                val axes = config.radialAxes.coerceIn(3, 16)
                val stepRad = (2.0 * PI / axes).toFloat()
                val includeMirror = config.mode == SymmetryMode.MANDALA_KALEIDOSCOPE
                if (includeMirror) {
                    result += makeCopy("m0") { pt -> pt.copy(x = 2f * cx - pt.x, rot = -pt.rot) }
                }
                for (k in 1 until axes) {
                    val ang = stepRad * k
                    val c = cos(ang)
                    val s = sin(ang)
                    result += makeCopy("r$k") { pt ->
                        val dx = pt.x - cx
                        val dy = pt.y - cy
                        pt.copy(x = cx + dx * c - dy * s, y = cy + dx * s + dy * c, rot = pt.rot + ang)
                    }
                    if (includeMirror) {
                        result += makeCopy("rm$k") { pt ->
                            val mx = -(pt.x - cx)
                            val my = pt.y - cy
                            pt.copy(x = cx + mx * c - my * s, y = cy + mx * s + my * c, rot = -pt.rot + ang)
                        }
                    }
                }
            }
        }
        return result
    }
}

/**
 * CAD-Lite Snap & Engineering Dimensioning engine for Sketch (Engineering) mode:
 * - Grid Snap, Ortho Lock (X/Y), Isometric 30° Axis Lock, Vertex/Endpoint Snap, Compass Arc projection.
 */
object CadSnapEngine {

    fun snapWorldPoint(
        wx: Float,
        wy: Float,
        strokeStartX: Float?,
        strokeStartY: Float?,
        guides: PrecisionGuidesState,
        existingEndpoints: List<Pair<Float, Float>> = emptyList(),
        vertexSnapRadius: Float = 14f,
    ): Pair<Float, Float> {
        var x = wx
        var y = wy

        // 1. Compass circular arc projection when Compass guide is active
        if (guides.compassVisible) {
            val ang = atan2((y - guides.compassCenterY).toDouble(), (x - guides.compassCenterX).toDouble())
            val r = guides.compassRadiusWorld.coerceAtLeast(16f)
            return (guides.compassCenterX + cos(ang).toFloat() * r) to
                (guides.compassCenterY + sin(ang).toFloat() * r)
        }

        // 2. Ortho Lock (0°/90°) relative to stroke start
        if (guides.orthoLockEnabled && strokeStartX != null && strokeStartY != null) {
            val dx = x - strokeStartX
            val dy = y - strokeStartY
            if (abs(dx) >= abs(dy)) {
                y = strokeStartY
            } else {
                x = strokeStartX
            }
        } else if (guides.isometric30LockEnabled && strokeStartX != null && strokeStartY != null) {
            // 3. Isometric 30° / 90° / 150° axis lock
            val dx = x - strokeStartX
            val dy = y - strokeStartY
            val dist = hypot(dx, dy)
            if (dist > 2f) {
                val rawDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                val isoAngles = floatArrayOf(30f, 90f, 150f, -30f, -90f, -150f)
                val best = isoAngles.minBy { abs(angleDiffDeg(rawDeg, it)) }
                val rad = Math.toRadians(best.toDouble())
                x = strokeStartX + cos(rad).toFloat() * dist
                y = strokeStartY + sin(rad).toFloat() * dist
            }
        }

        // 4. Grid Snap
        if (guides.gridSnapEnabled) {
            val step = guides.gridSnapStepWorld.coerceAtLeast(8f)
            x = (x / step).roundToInt() * step
            y = (y / step).roundToInt() * step
        }

        // 5. Vertex / Endpoint Snap
        if (guides.vertexSnapEnabled && existingEndpoints.isNotEmpty()) {
            val nearest = existingEndpoints.minByOrNull { (ex, ey) -> hypot(x - ex, y - ey) }
            if (nearest != null && hypot(x - nearest.first, y - nearest.second) <= vertexSnapRadius) {
                x = nearest.first
                y = nearest.second
            }
        }

        return x to y
    }

    fun formatDimensionLabel(
        lengthWorldPx: Float,
        unit: MeasurementUnit = MeasurementUnit.MM,
        scaleFactor: Float = 1.0f,
        ppi: Float = 309f,
    ): String {
        val mm = (lengthWorldPx / ppi) * 25.4f * scaleFactor
        val valInUnit = mm / unit.mmPerUnit
        val rounded = (valInUnit * 10f).roundToInt() / 10f
        return "$rounded ${unit.suffix}"
    }

    private fun angleDiffDeg(a: Float, b: Float): Float {
        var d = (a - b) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }
}

/**
 * Vector Liquify deformation engine (Push, Pinch, Expand, Twirl) for Drawing mode.
 */
object LiquifyEngine {

    fun deformPoints(
        points: List<StrokePoint>,
        brushX: Float,
        brushY: Float,
        dragDx: Float,
        dragDy: Float,
        radius: Float,
        strength: Float,
        mode: LiquifyMode,
    ): List<StrokePoint> {
        if (points.isEmpty() || radius <= 1f) return points
        val r = radius.coerceAtLeast(8f)
        val s = strength.coerceIn(0.05f, 1.0f)
        return points.map { pt ->
            val dx = pt.x - brushX
            val dy = pt.y - brushY
            val dist = hypot(dx, dy)
            if (dist >= r) {
                pt
            } else {
                val falloff = (1f - dist / r).let { it * it } * s
                when (mode) {
                    LiquifyMode.PUSH -> pt.copy(
                        x = pt.x + dragDx * falloff,
                        y = pt.y + dragDy * falloff,
                    )
                    LiquifyMode.PINCH -> pt.copy(
                        x = pt.x - dx * falloff * 0.35f,
                        y = pt.y - dy * falloff * 0.35f,
                    )
                    LiquifyMode.EXPAND -> pt.copy(
                        x = pt.x + dx * falloff * 0.35f,
                        y = pt.y + dy * falloff * 0.35f,
                    )
                    LiquifyMode.TWIRL -> {
                        val angle = falloff * 0.65f
                        val c = cos(angle)
                        val sn = sin(angle)
                        pt.copy(
                            x = brushX + dx * c - dy * sn,
                            y = brushY + dx * sn + dy * c,
                        )
                    }
                }
            }
        }
    }
}
