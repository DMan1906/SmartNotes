package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.PressureCurve
import com.smartnotes.engine.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class BrushPreset(
    val tool: BrushTool,
    val baseWidth: Float,
    val opacity: Float,
    val pressureCurve: PressureCurve,
    val stabilizerStrength: Float, // 0.0 (raw 120Hz) .. 0.9 (heavy smoothing)
    val tiltShadingFactor: Float,  // 0.0 .. 1.0 (graphite/charcoal shading)
    val barrelRollAspect: Float,   // 1.0 (round nib) .. 4.0 (chisel/calligraphy nib)
    val blendMode: BlendModeType,
    val textureGrain: Float,       // 0.0 (smooth vector) .. 1.0 (graphite/watercolor)
)

/**
 * Computed per-sample rendering parameters consumed by Android Jetpack Ink / Canvas renderer.
 */
data class EvaluatedBrushStamp(
    val x: Float,
    val y: Float,
    val majorRadius: Float,
    val minorRadius: Float,
    val nibAngleRadians: Float,
    val alpha: Float,
    val grainStrength: Float,
)

/**
 * Parametric Brush Engine supporting Technical Pen, Calligraphy Pen (pressure + barrel roll),
 * Graphite Pencil (tilt shading + texture), Highlighter (semi-transparent multiply underlay),
 * Watercolor Soft Brush, and Eraser modes, plus a low-latency EMA Stroke Stabilizer.
 */
object BrushEngine {

    fun defaultPreset(tool: BrushTool): BrushPreset = when (tool) {
        BrushTool.FOUNTAIN_PEN, BrushTool.CALLIGRAPHY_PEN -> BrushPreset(
            tool = tool,
            baseWidth = 4.5f,
            opacity = 1.0f,
            pressureCurve = PressureCurve.EXPONENTIAL,
            stabilizerStrength = 0.35f,
            tiltShadingFactor = 0.15f,
            barrelRollAspect = 3.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.0f,
        )
        BrushTool.BALLPOINT_PEN -> BrushPreset(
            tool = tool,
            baseWidth = 2.6f,
            opacity = 0.94f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.2f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 1.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.05f,
        )
        BrushTool.TECHNICAL_PEN, BrushTool.FINELINER, BrushTool.MECHANICAL_PENCIL -> BrushPreset(
            tool = tool,
            baseWidth = if (tool == BrushTool.MECHANICAL_PENCIL) 1.8f else 2.8f,
            opacity = if (tool == BrushTool.MECHANICAL_PENCIL) 0.85f else 1.0f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.25f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 1.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = if (tool == BrushTool.MECHANICAL_PENCIL) 0.25f else 0.0f,
        )
        BrushTool.GRAPHITE_PENCIL, BrushTool.CHARCOAL_PENCIL, BrushTool.PASTEL_BRUSH -> BrushPreset(
            tool = tool,
            baseWidth = if (tool == BrushTool.CHARCOAL_PENCIL) 9.0f else if (tool == BrushTool.PASTEL_BRUSH) 14.0f else 4.2f,
            opacity = if (tool == BrushTool.CHARCOAL_PENCIL) 0.78f else 0.82f,
            pressureCurve = PressureCurve.LOGARITHMIC,
            stabilizerStrength = 0.15f,
            tiltShadingFactor = 0.90f,
            barrelRollAspect = 1.5f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.75f,
        )
        BrushTool.HIGHLIGHTER, BrushTool.ALCOHOL_MARKER -> BrushPreset(
            tool = tool,
            baseWidth = if (tool == BrushTool.ALCOHOL_MARKER) 16.0f else 22.0f,
            opacity = if (tool == BrushTool.ALCOHOL_MARKER) 0.52f else 0.36f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.5f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 2.8f,
            blendMode = BlendModeType.MULTIPLY,
            textureGrain = 0.0f,
        )
        BrushTool.WATERCOLOR_BRUSH, BrushTool.AIRBRUSH, BrushTool.SMUDGE_BLEND -> BrushPreset(
            tool = tool,
            baseWidth = if (tool == BrushTool.AIRBRUSH) 26.0f else 18.0f,
            opacity = if (tool == BrushTool.AIRBRUSH) 0.32f else 0.48f,
            pressureCurve = PressureCurve.LOGARITHMIC,
            stabilizerStrength = 0.35f,
            tiltShadingFactor = 0.35f,
            barrelRollAspect = 1.2f,
            blendMode = if (tool == BrushTool.WATERCOLOR_BRUSH) BlendModeType.MULTIPLY else BlendModeType.NORMAL,
            textureGrain = 0.3f,
        )
        BrushTool.OIL_IMPASTO, BrushTool.INKING_GPEN -> BrushPreset(
            tool = tool,
            baseWidth = if (tool == BrushTool.OIL_IMPASTO) 16.0f else 5.0f,
            opacity = 1.0f,
            pressureCurve = PressureCurve.EXPONENTIAL,
            stabilizerStrength = 0.4f,
            tiltShadingFactor = 0.25f,
            barrelRollAspect = if (tool == BrushTool.OIL_IMPASTO) 2.4f else 1.6f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = if (tool == BrushTool.OIL_IMPASTO) 0.45f else 0.0f,
        )
        BrushTool.CONSTRUCTION_LINE, BrushTool.DASHED_PEN, BrushTool.HATCHING_PEN -> BrushPreset(
            tool = tool,
            baseWidth = 2.0f,
            opacity = if (tool == BrushTool.CONSTRUCTION_LINE) 0.7f else 0.9f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.3f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 1.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.0f,
        )
        BrushTool.ERASER_STROKE, BrushTool.ERASER_PARTIAL, BrushTool.KNEADED_ERASER -> BrushPreset(
            tool = tool,
            baseWidth = 22.0f,
            opacity = if (tool == BrushTool.KNEADED_ERASER) 0.55f else 1.0f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.0f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 1.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.0f,
        )
        else -> BrushPreset(
            tool = tool,
            baseWidth = 4.0f,
            opacity = 1.0f,
            pressureCurve = PressureCurve.LINEAR,
            stabilizerStrength = 0.25f,
            tiltShadingFactor = 0.0f,
            barrelRollAspect = 1.0f,
            blendMode = BlendModeType.NORMAL,
            textureGrain = 0.0f,
        )
    }

    /**
     * Evaluates brush width, nib ellipse, angle, and shading opacity for a single Focus Pen sample.
     * Supports full 16,384 pressure levels, real 3.5x-5x tilt shading (tilt > 0.30 rad) on Graphite/Charcoal,
     * barrel-roll chisel modulation on Fountain/Marker/Highlighter, and elastic taper on Inking G-Pen.
     */
    fun evaluateStamp(point: StrokePoint, preset: BrushPreset): EvaluatedBrushStamp {
        val pressure = point.p.coerceIn(0.05f, 1.0f)
        val tiltRad = point.tilt.coerceIn(0f, PI.toFloat() * 0.5f)
        val tiltNormalized = (tiltRad / (PI.toFloat() / 2f)).coerceIn(0f, 1f)

        val widthMultiplier = when (preset.tool) {
            BrushTool.TECHNICAL_PEN, BrushTool.FINELINER, BrushTool.MECHANICAL_PENCIL,
            BrushTool.CONSTRUCTION_LINE, BrushTool.DASHED_PEN -> 1.0f // crisp monoline

            BrushTool.BALLPOINT_PEN -> 0.82f + 0.36f * pressure

            BrushTool.FOUNTAIN_PEN, BrushTool.CALLIGRAPHY_PEN -> {
                val directional = 0.42f + 0.58f * abs(sin(point.rot))
                (0.30f + 1.35f * pressure) * directional
            }

            BrushTool.INKING_GPEN -> {
                // Elastic comic G-Pen: sharp taper at light pressure, bold swell under firm pressure
                0.18f + 1.85f * (pressure * pressure)
            }

            BrushTool.GRAPHITE_PENCIL, BrushTool.CHARCOAL_PENCIL, BrushTool.PASTEL_BRUSH -> {
                // Real Tilt Shading: when stylus tilt > 0.30 rad, side of lead widens 3.5x - 5.0x!
                val tiltSpread = if (tiltRad > 0.30f) {
                    val t = ((tiltRad - 0.30f) / 1.0f).coerceIn(0f, 1f)
                    1.0f + t * (if (preset.tool == BrushTool.CHARCOAL_PENCIL) 4.0f else 3.2f)
                } else {
                    1.0f
                }
                (0.50f + 0.70f * pressure) * tiltSpread
            }

            BrushTool.HIGHLIGHTER, BrushTool.ALCOHOL_MARKER -> {
                // Chisel tip sensitive to barrel roll orientation
                0.65f + 0.35f * abs(sin(point.rot))
            }

            BrushTool.WATERCOLOR_BRUSH, BrushTool.AIRBRUSH, BrushTool.OIL_IMPASTO, BrushTool.SMUDGE_BLEND -> {
                0.45f + 1.45f * pressure
            }

            else -> 1.0f
        }

        val majorRadius = (preset.baseWidth * widthMultiplier * 0.5f).coerceAtLeast(0.5f)
        val minorRadius = (majorRadius / preset.barrelRollAspect.coerceAtLeast(1f)).coerceAtLeast(0.4f)

        val effectiveAlpha = when (preset.tool) {
            BrushTool.GRAPHITE_PENCIL, BrushTool.CHARCOAL_PENCIL -> {
                // Side-lead tilt shading lowers opacity softly like real pencil shading on paper
                val tiltSoften = if (tiltRad > 0.30f) {
                    val t = ((tiltRad - 0.30f) / 1.0f).coerceIn(0f, 1f)
                    1.0f - (t * 0.52f)
                } else {
                    1.0f
                }
                (preset.opacity * (0.30f + 0.70f * pressure) * tiltSoften).coerceIn(0.08f, 1f)
            }
            BrushTool.WATERCOLOR_BRUSH, BrushTool.AIRBRUSH -> (preset.opacity * (0.25f + 0.75f * pressure)).coerceIn(0.06f, 0.9f)
            else -> preset.opacity
        }

        return EvaluatedBrushStamp(
            x = point.x,
            y = point.y,
            majorRadius = majorRadius,
            minorRadius = minorRadius,
            nibAngleRadians = point.rot,
            alpha = effectiveAlpha,
            grainStrength = preset.textureGrain * (0.5f + 0.5f * tiltNormalized),
        )
    }

    /**
     * Smooths a sequence of raw 120Hz points using exponential moving average stabilization,
     * preserving endpoints exactly so strokes start/stop crisply.
     */
    fun stabilizeStroke(points: List<StrokePoint>, strength: Float): List<StrokePoint> {
        val clamped = strength.coerceIn(0f, 0.92f)
        if (points.size <= 2 || clamped <= 0.01f) return points

        val alpha = 1.0f - clamped
        val result = ArrayList<StrokePoint>(points.size)
        result += points.first()

        var prevX = points.first().x
        var prevY = points.first().y
        var prevP = points.first().p

        for (i in 1 until points.size - 1) {
            val pt = points[i]
            val sx = prevX + alpha * (pt.x - prevX)
            val sy = prevY + alpha * (pt.y - prevY)
            val sp = prevP + alpha * (pt.p - prevP)
            result += pt.copy(x = sx, y = sy, p = sp)
            prevX = sx
            prevY = sy
            prevP = sp
        }
        result += points.last()
        return result
    }
}
