package com.smartnotes.tablet.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.View
import com.smartnotes.engine.brush.BrushRenderEngine
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.StrokeArcLengthResampler
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.LineStyleType
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.tools.CadSnapEngine
import com.smartnotes.engine.tools.MeasurementUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Zero-allocation 6-Engine Pro Stroke Renderer shared identically by the 120Hz Canvas
 * and the Xiaomi Canvas Live S-Curve Preview Popover / Brush Library!
 *
 * 6 Distinct Rendering Engines:
 * 1. VECTOR_RIBBON       -> Crisp vector / true variable-width filled polygon ribbon (pressure + velocity + taper + barrel roll)
 * 2. GRAIN_TEXTURE       -> Procedural paper-tooth BitmapShader + authentic Tilt Shading up to 4.5x + Pencil Hardness (2H/HB/2B/6B)
 * 3. WET_PIGMENT_STAMP   -> Organic marbled watercolor stamp with edge darkening & elastic tapered belly
 * 4. GAUSSIAN_SOFT_STAMP -> Cumulative feathered Gaussian airbrush spray & Neon additive glow + bright core
 * 5. BRISTLE_SMUDGE      -> Directional multi-bristle oil/gouache/sumi/smudge stamp rotated along stroke + barrel roll
 * 6. PATTERN_STAMP       -> Technical ISO line styles, parallel/cross hatching, halftone screentone, deterministic stipple/noise
 */
class ProStrokeRenderer {

    private val cachedStrokePaths = HashMap<String, Path>(320)
    private val cachedResampledStrokes = HashMap<String, List<StrokePoint>>(320)
    private val reusablePath = Path()
    private val reusableRect = RectF()
    private val strokeBoundsRect = RectF()
    private val wetStrokeLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = Matrix()

    // Pre-allocated Paints (ZERO allocations inside onDraw!)
    private val vectorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    // Sharp Miter polygon paint (preserves Fix #3: exact 90° corners for Squares/Rectangles/Triangles)
    private val polygonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeMiter = 10f
        strokeCap = Paint.Cap.SQUARE
    }
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val neonCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val dimensionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        textSize = 13f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    // Pre-allocated DashPathEffects
    private val dashEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    private val dotEffect = DashPathEffect(floatArrayOf(2.5f, 7.5f), 0f)
    private val dashDotEffect = DashPathEffect(floatArrayOf(14f, 6f, 3f, 6f), 0f)

    // Pre-allocated Multiply xfermode + tiny color-filter cache (avoids allocating PorterDuffColorFilter per stamp!)
    private val multiplyXfer = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val screenXfer = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private var lastFilterColor: Int = Int.MIN_VALUE
    private var cachedTintFilter: PorterDuffColorFilter? = null

    fun clearCache() {
        cachedStrokePaths.clear()
        cachedResampledStrokes.clear()
    }

    fun invalidateStroke(strokeId: String) {
        cachedStrokePaths.remove(strokeId)
        cachedStrokePaths.remove("${strokeId}_core")
        cachedResampledStrokes.remove(strokeId)
    }

    private fun getOrResamplePoints(
        strokeId: String?,
        points: List<StrokePoint>,
        baseWidth: Float,
        spacingFactor: Float,
        predicted: Pair<Float, Float>?,
    ): List<StrokePoint> {
        if (points.size < 2) return points
        if (strokeId != null && predicted == null) {
            return cachedResampledStrokes.getOrPut(strokeId) {
                StrokeArcLengthResampler.resample(points, baseWidth, spacingFactor)
            }
        }
        return StrokeArcLengthResampler.resample(points, baseWidth, spacingFactor, maxOutputPoints = 1800)
    }

    private fun tintFilterFor(rgbColor: Int): PorterDuffColorFilter {
        val opaque = rgbColor or (0xFF shl 24)
        if (opaque != lastFilterColor || cachedTintFilter == null) {
            lastFilterColor = opaque
            cachedTintFilter = PorterDuffColorFilter(opaque, PorterDuff.Mode.SRC_IN)
        }
        return cachedTintFilter!!
    }

    fun renderStroke(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        colorHex: String,
        baseWidth: Float,
        rawParams: StrokeBrushParams?,
        shapeType: ShapeType,
        safeZoom: Float,
        layerBlendMode: BlendModeType = BlendModeType.NORMAL,
        measurementUnit: MeasurementUnit = MeasurementUnit.MM,
        scaleFactor: Float = 1.0f,
        isDarkCanvas: Boolean = true,
    ): Int {
        if (points.isEmpty()) return 0
        val def = ProBrushEngine.definitionFor(tool)
        val params = rawParams ?: def.defaultParams
        val argb = ColorMath.hexToArgbInt(colorHex)
        val baseOpacity = params.opacity.coerceIn(0.05f, 1.0f)

        // 1. Sharp Miter polygons (Fix #3: TRIANGLE / RECTANGLE / SQUARE / POLYGON ALWAYS sharp Miter!)
        val isSharpPolygon = shapeType in setOf(ShapeType.TRIANGLE, ShapeType.RECTANGLE, ShapeType.SQUARE, ShapeType.POLYGON)
        if (isSharpPolygon && points.size >= 3) {
            polygonPaint.color = argb
            polygonPaint.alpha = (baseOpacity * 255f).toInt().coerceIn(20, 255)
            polygonPaint.strokeWidth = baseWidth.coerceAtLeast(1.2f)
            polygonPaint.pathEffect = null
            polygonPaint.blendMode = toAndroidBlendMode(layerBlendMode)
            val path = getOrBuildPolygonPath(strokeId, points)
            canvas.drawPath(path, polygonPaint)
            return 1
        }

        // 2. Dispatch to the exact real rendering engine for this brush
        return when (def.renderEngine) {
            BrushRenderEngine.VECTOR_RIBBON -> drawVectorRibbon(
                canvas, strokeId, points, predicted, tool, argb, baseWidth, params, shapeType, safeZoom, layerBlendMode, measurementUnit, scaleFactor, isDarkCanvas,
            )
            BrushRenderEngine.GRAIN_TEXTURE -> drawGrainTexture(
                canvas, strokeId, points, predicted, tool, argb, baseWidth, params, safeZoom, layerBlendMode,
            )
            BrushRenderEngine.WET_PIGMENT_STAMP -> drawWetPigment(
                canvas, strokeId, points, predicted, argb, baseWidth, params, safeZoom, layerBlendMode, isDarkCanvas,
            )
            BrushRenderEngine.GAUSSIAN_SOFT_STAMP -> drawGaussianSoftOrNeon(
                canvas, strokeId, points, predicted, tool, argb, baseWidth, params, safeZoom, layerBlendMode,
            )
            BrushRenderEngine.BRISTLE_SMUDGE -> drawBristleOrSmudge(
                canvas, strokeId, points, predicted, tool, argb, baseWidth, params, safeZoom, layerBlendMode,
            )
            BrushRenderEngine.PATTERN_STAMP -> drawPatternStroke(
                canvas, strokeId, points, predicted, tool, argb, baseWidth, params, safeZoom, layerBlendMode,
            )
        }
    }

    // =========================================================================
    // ENGINE 1: VECTOR_RIBBON (Ballpoint, Gel, Technical, Fountain, Calligraphy, G-Pen, Chisel Markers)
    // =========================================================================
    private fun drawVectorRibbon(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        shapeType: ShapeType,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
        measurementUnit: MeasurementUnit,
        scaleFactor: Float,
        isDarkCanvas: Boolean,
    ): Int {
        val isTranslucentMarker = tool == BrushTool.HIGHLIGHTER ||
            tool == BrushTool.ALCOHOL_MARKER ||
            tool == BrushTool.ALCOHOL_BRUSH_MARKER
        // Adaptive blending by background luminance: NEVER use MULTIPLY on dark canvas (#0D0E12)!
        val useMultiply = isTranslucentMarker && !isDarkCanvas
        val effectiveOpacity = if (isTranslucentMarker && isDarkCanvas) {
            params.opacity.coerceIn(0.32f, 0.72f)
        } else {
            params.opacity
        }
        val alpha = (effectiveOpacity * 255f).toInt().coerceIn(14, 255)

        // Single dot tap
        if (points.size == 1) {
            ribbonFillPaint.color = argb
            ribbonFillPaint.alpha = alpha
            ribbonFillPaint.xfermode = if (useMultiply) multiplyXfer else null
            if (!useMultiply) ribbonFillPaint.blendMode = toAndroidBlendMode(layerBlendMode)
            canvas.drawCircle(points[0].x, points[0].y, (baseWidth * 0.5f).coerceAtLeast(1f), ribbonFillPaint)
            ribbonFillPaint.xfermode = null
            return 1
        }

        // True variable-width filled polygon ribbon for Fountain / Calligraphy / Flat Italic / Brush Lettering / G-Pen / Chisel Markers
        val usesFilledRibbon = shapeType == ShapeType.FREEHAND && tool in setOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.CALLIGRAPHY_PEN,
            BrushTool.FLAT_ITALIC_NIB,
            BrushTool.BRUSH_LETTERING,
            BrushTool.INKING_GPEN,
            BrushTool.HIGHLIGHTER,
            BrushTool.ALCOHOL_MARKER,
            BrushTool.ALCOHOL_BRUSH_MARKER,
        )

        if (usesFilledRibbon) {
            ribbonFillPaint.color = argb
            ribbonFillPaint.alpha = alpha
            if (useMultiply) {
                ribbonFillPaint.xfermode = multiplyXfer
            } else {
                ribbonFillPaint.xfermode = null
                ribbonFillPaint.blendMode = toAndroidBlendMode(layerBlendMode)
            }
            val path = if (strokeId != null && predicted == null) {
                cachedStrokePaths.getOrPut(strokeId) {
                    val smoothPts = StrokeArcLengthResampler.resample(points, baseWidth, brushSpacingFactor = 0.22f)
                    buildRibbonPath(smoothPts, baseWidth, params, tool)
                }
            } else {
                val smoothPts = StrokeArcLengthResampler.resample(points, baseWidth, brushSpacingFactor = 0.24f, maxOutputPoints = 1200)
                buildRibbonPathInto(reusablePath, smoothPts, baseWidth, params, tool)
            }
            canvas.drawPath(path, ribbonFillPaint)
            ribbonFillPaint.xfermode = null
            return 1
        }

        // Crisp Ballpoint / Gel / Technical / Fineliner / Posca / Callout / Dimension vector stroke
        vectorStrokePaint.color = argb
        vectorStrokePaint.alpha = alpha
        vectorStrokePaint.strokeWidth = baseWidth.coerceAtLeast(0.8f)
        vectorStrokePaint.xfermode = null
        vectorStrokePaint.blendMode = toAndroidBlendMode(layerBlendMode)
        vectorStrokePaint.pathEffect = if (safeZoom >= 0.30f) lineStyleToEffect(params.lineStyle) else null

        val path = if (strokeId != null && predicted == null) {
            cachedStrokePaths.getOrPut(strokeId) { buildSmoothPath(points, straight = shapeType != ShapeType.FREEHAND) }
        } else {
            reusablePath.apply {
                reset()
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                if (predicted != null) lineTo(predicted.first, predicted.second)
            }
        }
        canvas.drawPath(path, vectorStrokePaint)
        vectorStrokePaint.pathEffect = null

        var calls = 1
        // Engineering Live Dimensioning (Cote Live): draw end ticks + exact mm/cm/in readout!
        if (tool == BrushTool.DIMENSION_TOOL && points.size >= 2) {
            val p0 = points.first()
            val p1 = points.last()
            val dx = p1.x - p0.x
            val dy = p1.y - p0.y
            val dist = hypot(dx, dy)
            if (dist >= 12f) {
                val nx = -dy / dist * 8f
                val ny = dx / dist * 8f
                canvas.drawLine(p0.x - nx, p0.y - ny, p0.x + nx, p0.y + ny, vectorStrokePaint)
                canvas.drawLine(p1.x - nx, p1.y - ny, p1.x + nx, p1.y + ny, vectorStrokePaint)
                val label = CadSnapEngine.formatDimensionLabel(dist, measurementUnit, scaleFactor)
                val mx = (p0.x + p1.x) * 0.5f + nx * 1.4f
                val my = (p0.y + p1.y) * 0.5f + ny * 1.4f
                dimensionTextPaint.textSize = (13f / safeZoom.coerceAtLeast(0.45f)).coerceIn(9f, 24f)
                canvas.drawText(label, mx, my, dimensionTextPaint)
                calls += 3
            }
        }
        return calls
    }

    // =========================================================================
    // ENGINE 2: GRAIN_TEXTURE (Graphite Pencil 2H/HB/2B/6B, 6B Soft, Mechanical, Charcoal, Conté, Pastel, Dry Ink)
    // =========================================================================
    private fun drawGrainTexture(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
    ): Int {
        val isCoarse = tool == BrushTool.CHARCOAL_PENCIL ||
            tool == BrushTool.COMPRESSED_CHARCOAL ||
            tool == BrushTool.PASTEL_BRUSH ||
            tool == BrushTool.DRY_INK_PEN
        val shader = if (isCoarse) BrushTextureAtlas.charcoalShader else BrushTextureAtlas.graphiteShader
        val grainScale = (1.35f - params.grain.coerceIn(0f, 1f) * 0.65f).coerceIn(0.45f, 1.8f)
        shaderMatrix.setScale(grainScale, grainScale)
        shader.setLocalMatrix(shaderMatrix)

        grainPaint.shader = shader
        grainPaint.colorFilter = tintFilterFor(argb)
        grainPaint.blendMode = toAndroidBlendMode(layerBlendMode)

        val hardnessDarkness = if (!isCoarse) params.hardness.darkness else 0.94f
        val baseAlpha = (params.opacity * hardnessDarkness).coerceIn(0.10f, 1f)
        val tiltSens = params.tiltSensitivity.coerceIn(0f, 1f)

        // Low-zoom fast path: 1 cached draw call
        if (safeZoom < 0.25f && strokeId != null && predicted == null) {
            grainPaint.strokeWidth = baseWidth.coerceAtLeast(1.2f)
            grainPaint.alpha = (baseAlpha * 255f).toInt().coerceIn(20, 255)
            val path = cachedStrokePaths.getOrPut(strokeId) { buildSmoothPath(points, straight = true) }
            canvas.drawPath(path, grainPaint)
            return 1
        }

        if (points.size == 1) {
            grainPaint.strokeWidth = baseWidth.coerceAtLeast(1.4f)
            grainPaint.alpha = (baseAlpha * 255f).toInt().coerceIn(20, 255)
            canvas.drawPoint(points[0].x, points[0].y, grainPaint)
            return 1
        }

        val drawPts = getOrResamplePoints(strokeId, points, baseWidth, spacingFactor = 0.22f, predicted = predicted)
        var calls = 0
        val step = if (drawPts.size > 380 && safeZoom < 0.5f) 2 else 1
        var i = step
        while (i < drawPts.size) {
            val p0 = drawPts[i - step]
            val p1 = drawPts[i]
            val pressure = p1.p.coerceIn(0.08f, 1f)
            val tiltRad = p1.tilt.coerceIn(0f, PI.toFloat() * 0.5f)
            // Authentic side-of-lead Tilt Shading: widens up to 4.5x when tilted > 0.28 rad!
            val tiltSpread = if (tiltRad > 0.28f && tiltSens > 0.05f) {
                val t = ((tiltRad - 0.28f) / 1.0f).coerceIn(0f, 1f)
                1f + t * tiltSens * (if (isCoarse) 3.8f else 3.4f)
            } else {
                1f
            }
            val tiltDensityDrop = if (tiltRad > 0.28f && tiltSens > 0.05f) {
                val t = ((tiltRad - 0.28f) / 1.0f).coerceIn(0f, 1f)
                1f - t * tiltSens * 0.48f
            } else {
                1f
            }

            val pMod = (1f - params.pressureSensitivity * 0.5f) + params.pressureSensitivity * 0.85f * pressure
            grainPaint.strokeWidth = (baseWidth * pMod * tiltSpread).coerceAtLeast(1.0f)
            grainPaint.alpha = (baseAlpha * (0.35f + 0.65f * pressure) * tiltDensityDrop * 255f).toInt().coerceIn(18, 255)
            canvas.drawLine(p0.x, p0.y, p1.x, p1.y, grainPaint)
            calls++
            i += step
        }
        if (predicted != null) {
            val last = drawPts.last()
            canvas.drawLine(last.x, last.y, predicted.first, predicted.second, grainPaint)
            calls++
        }
        return calls
    }

    // =========================================================================
    // ENGINE 3: WET_PIGMENT_STAMP (Wet Watercolor Brush, Watercolor Wash)
    // =========================================================================
    private fun drawWetPigment(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
        isDarkCanvas: Boolean,
    ): Int {
        val stamp = BrushTextureAtlas.wetPigmentStamp
        val wetness = params.wetness.coerceIn(0.1f, 1f)
        val sens = params.pressureSensitivity.coerceIn(0f, 1f)
        val baseSpacing = params.spacing.coerceIn(0.10f, 0.35f)
        val zoomCoarsen = if (safeZoom < 0.35f) (0.35f / safeZoom.coerceAtLeast(0.08f)).coerceAtMost(3.2f) else 1f
        val rngSeed = strokeId?.hashCode() ?: 17

        // Smooth Catmull-Rom arc-length resampling (cached per finalized stroke) for 100% continuous fast sweeps
        val resampled = getOrResamplePoints(strokeId, points, baseWidth, baseSpacing, predicted)

        // Compute tight stroke bounds for per-stroke offscreen saveLayer isolation:
        // Prevents intra-stroke stamp overlap from crushing translucency into a solid dark block,
        // while allowing a second stroke drawn over the first to layer naturally!
        val pad = (baseWidth * 1.45f).coerceAtLeast(16f)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (pt in resampled) {
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }
        if (predicted != null) {
            if (predicted.first < minX) minX = predicted.first
            if (predicted.second < minY) minY = predicted.second
            if (predicted.first > maxX) maxX = predicted.first
            if (predicted.second > maxY) maxY = predicted.second
        }
        strokeBoundsRect.set(minX - pad, minY - pad, maxX + pad, maxY + pad)

        // Adaptive blending by canvas background luminance:
        // - Light canvas (>0.5 lum): MULTIPLY for authentic pigment absorption on paper
        // - Dark canvas (#0D0E12, <=0.5 lum): SRC_OVER with calibrated translucent alpha (0.45..0.85) so colors stay vivid!
        val strokeLayerOpacity = if (isDarkCanvas) {
            (params.opacity * (0.46f + 0.39f * wetness)).coerceIn(0.28f, 0.85f)
        } else {
            (params.opacity * (0.55f + 0.35f * wetness)).coerceIn(0.25f, 0.90f)
        }
        wetStrokeLayerPaint.alpha = (strokeLayerOpacity * 255f).toInt().coerceIn(24, 235)
        if (!isDarkCanvas && layerBlendMode == BlendModeType.NORMAL) {
            wetStrokeLayerPaint.xfermode = multiplyXfer
        } else {
            wetStrokeLayerPaint.xfermode = null
            wetStrokeLayerPaint.blendMode = toAndroidBlendMode(layerBlendMode)
        }

        val saveCount = canvas.saveLayer(strokeBoundsRect, wetStrokeLayerPaint)
        stampPaint.colorFilter = tintFilterFor(argb)
        stampPaint.xfermode = null
        stampPaint.blendMode = BlendMode.SRC_OVER

        val calls = stampAlongStroke(
            canvas = canvas,
            stamp = stamp,
            points = resampled,
            predicted = predicted,
            baseWidth = baseWidth,
            spacingRatio = baseSpacing * zoomCoarsen,
            maxStamps = if (safeZoom < 0.35f) 96 else 900,
        ) { x, y, progress, pressure, _, tangentRad, idx ->
            val startTaper = if (progress < 0.16f) (1f - params.taperStart) + params.taperStart * (progress / 0.16f) else 1f
            val endTaper = if (progress > 0.70f) (1f - params.taperEnd) + params.taperEnd * ((1f - progress) / 0.30f) else 1f
            val radius = (baseWidth * 0.54f * ((1f - sens) + sens * (0.30f + 1.10f * pressure)) * startTaper * endTaper).coerceAtLeast(2.0f)
            // Inside the isolated stroke layer, stamps build soft marbled granulation & pigment edge pooling
            val intraAlpha = ((0.30f + 0.42f * pressure) * (0.75f + 0.25f * wetness) * 255f).toInt().coerceIn(36, 210)
            stampPaint.alpha = intraAlpha
            val jitterDeg = (((rngSeed + idx * 31) and 0xFF) / 255f - 0.5f) * 32f
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(Math.toDegrees(tangentRad.toDouble()).toFloat() + jitterDeg)
            reusableRect.set(-radius * 1.08f, -radius * 0.94f, radius * 1.08f, radius * 0.94f)
            canvas.drawBitmap(stamp, null, reusableRect, stampPaint)
            canvas.restore()
        }
        canvas.restoreToCount(saveCount)
        wetStrokeLayerPaint.xfermode = null
        return calls
    }

    // =========================================================================
    // ENGINE 4: GAUSSIAN_SOFT_STAMP (Soft Airbrush, Hard Airbrush, Neon / Light Pen)
    // =========================================================================
    private fun drawGaussianSoftOrNeon(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
    ): Int {
        val isNeon = tool == BrushTool.NEON_LIGHT_PEN
        val stamp = if (params.softness >= 0.55f || isNeon) {
            BrushTextureAtlas.softGaussianStamp
        } else {
            BrushTextureAtlas.hardAirbrushStamp
        }

        stampPaint.colorFilter = tintFilterFor(argb)
        stampPaint.xfermode = if (isNeon) screenXfer else null
        if (!isNeon) stampPaint.blendMode = toAndroidBlendMode(layerBlendMode)

        val flow = params.flow.coerceIn(0.05f, 1.0f)
        val sens = params.pressureSensitivity.coerceIn(0f, 1f)
        val zoomCoarsen = if (safeZoom < 0.35f) (0.35f / safeZoom.coerceAtLeast(0.08f)).coerceAtMost(4f) else 1f
        val featherMult = if (isNeon) 1.35f else (0.70f + params.softness * 0.65f)

        val resampled = getOrResamplePoints(strokeId, points, baseWidth * featherMult, params.spacing.coerceIn(0.10f, 0.35f), predicted)
        var calls = stampAlongStroke(
            canvas = canvas,
            stamp = stamp,
            points = resampled,
            predicted = predicted,
            baseWidth = baseWidth * featherMult,
            spacingRatio = params.spacing.coerceIn(0.10f, 0.35f) * zoomCoarsen,
            maxStamps = if (safeZoom < 0.35f) 96 else 900,
        ) { x, y, _, pressure, _, _, _ ->
            val radius = (baseWidth * 0.55f * featherMult * ((1f - sens * 0.45f) + sens * 0.75f * pressure)).coerceAtLeast(3f)
            val a = (params.opacity * flow * (0.28f + 0.72f * pressure) * (if (isNeon) 0.55f else 0.42f) * 255f)
                .toInt().coerceIn(8, 220)
            stampPaint.alpha = a
            reusableRect.set(x - radius, y - radius, x + radius, y + radius)
            canvas.drawBitmap(stamp, null, reusableRect, stampPaint)
        }
        stampPaint.xfermode = null

        // Neon Pen adds a bright white-hot inner core right down the centerline!
        if (isNeon && points.size >= 2) {
            neonCorePaint.strokeWidth = (baseWidth * 0.24f).coerceAtLeast(1.8f)
            neonCorePaint.alpha = (params.opacity * 255f).toInt().coerceIn(80, 255)
            val path = if (strokeId != null && predicted == null) {
                cachedStrokePaths.getOrPut("${strokeId}_core") { buildSmoothPath(points, straight = false) }
            } else {
                reusablePath.apply {
                    reset()
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    if (predicted != null) lineTo(predicted.first, predicted.second)
                }
            }
            canvas.drawPath(path, neonCorePaint)
            calls++
        }
        return calls
    }

    // =========================================================================
    // ENGINE 5: BRISTLE_SMUDGE (Oil Bristle/Impasto, Gouache Flat, Palette Knife, Sumi Ink, Smudge)
    // =========================================================================
    private fun drawBristleOrSmudge(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
    ): Int {
        val isSmudge = tool == BrushTool.SMUDGE_BLEND
        val isSumi = tool == BrushTool.SUMI_INK_BRUSH
        val isKnife = tool == BrushTool.PALETTE_KNIFE
        val stamp = if (isSmudge && params.softness > 0.7f) BrushTextureAtlas.softGaussianStamp else BrushTextureAtlas.bristleStamp
        stampPaint.colorFilter = tintFilterFor(argb)
        stampPaint.xfermode = null
        stampPaint.blendMode = toAndroidBlendMode(layerBlendMode)

        val sens = params.pressureSensitivity.coerceIn(0f, 1f)
        val zoomCoarsen = if (safeZoom < 0.35f) (0.35f / safeZoom.coerceAtLeast(0.08f)).coerceAtMost(4f) else 1f
        val fixedAngleDeg = params.tipAngleDeg

        val resampled = getOrResamplePoints(strokeId, points, baseWidth, params.spacing.coerceIn(0.10f, 0.28f), predicted)
        return stampAlongStroke(
            canvas = canvas,
            stamp = stamp,
            points = resampled,
            predicted = predicted,
            baseWidth = baseWidth,
            spacingRatio = params.spacing.coerceIn(0.10f, 0.28f) * zoomCoarsen,
            maxStamps = if (safeZoom < 0.35f) 96 else 900,
        ) { x, y, progress, pressure, rotRad, tangentRad, _ ->
            val startTaper = if (progress < 0.14f) (1f - params.taperStart) + params.taperStart * (progress / 0.14f) else 1f
            val endTaper = if (progress > 0.70f) (1f - params.taperEnd) + params.taperEnd * ((1f - progress) / 0.30f) else 1f
            val rx = (baseWidth * 0.55f * ((1f - sens * 0.5f) + sens * 0.95f * pressure) * startTaper * endTaper).coerceAtLeast(1.8f)
            val ry = if (isKnife) (rx * 0.34f).coerceAtLeast(1.2f) else (rx * 0.62f).coerceAtLeast(1.4f)
            // Sumi dry-brush effect: tapers opacity subtly toward tail like ink running dry on rice paper
            val dryMod = if (isSumi) (1f - progress * 0.35f) else 1f
            val mixAlpha = if (isSmudge) params.colorMix.coerceIn(0.15f, 0.85f) * 0.48f else params.opacity * 0.68f
            stampPaint.alpha = (mixAlpha * (0.45f + 0.55f * pressure) * dryMod * 255f).toInt().coerceIn(14, 240)
            val angleDeg = if (abs(rotRad) > 0.02f) {
                Math.toDegrees(rotRad.toDouble()).toFloat()
            } else if (isKnife) {
                fixedAngleDeg
            } else {
                Math.toDegrees(tangentRad.toDouble()).toFloat()
            }
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(angleDeg)
            reusableRect.set(-rx, -ry, rx, ry)
            canvas.drawBitmap(stamp, null, reusableRect, stampPaint)
            canvas.restore()
        }
    }

    // =========================================================================
    // ENGINE 6: PATTERN_STAMP (Construction, Dashed/Centerline, Hatching, Halftone, Noise, Stippling)
    // =========================================================================
    private fun drawPatternStroke(
        canvas: Canvas,
        strokeId: String?,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        tool: BrushTool,
        argb: Int,
        baseWidth: Float,
        params: StrokeBrushParams,
        safeZoom: Float,
        layerBlendMode: BlendModeType,
    ): Int {
        // 6A. Technical dashed / dotted / centerline / construction lines
        if (tool == BrushTool.CONSTRUCTION_LINE || tool == BrushTool.DASHED_PEN) {
            vectorStrokePaint.color = argb
            vectorStrokePaint.alpha = (params.opacity * 255f).toInt().coerceIn(20, 255)
            vectorStrokePaint.strokeWidth = baseWidth.coerceAtLeast(0.8f)
            vectorStrokePaint.xfermode = null
            vectorStrokePaint.blendMode = toAndroidBlendMode(layerBlendMode)
            val style = if (tool == BrushTool.CONSTRUCTION_LINE && params.lineStyle == LineStyleType.SOLID) {
                LineStyleType.DASHED
            } else {
                params.lineStyle
            }
            vectorStrokePaint.pathEffect = if (safeZoom >= 0.30f) lineStyleToEffect(style) else null
            val path = if (strokeId != null && predicted == null) {
                cachedStrokePaths.getOrPut(strokeId) { buildSmoothPath(points, straight = false) }
            } else {
                reusablePath.apply {
                    reset()
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    if (predicted != null) lineTo(predicted.first, predicted.second)
                }
            }
            canvas.drawPath(path, vectorStrokePaint)
            vectorStrokePaint.pathEffect = null
            return 1
        }

        // 6B. Parallel / Cross-Hatching Brush (draws crisp parallel angled hatch strokes along path)
        if (tool == BrushTool.HATCHING_PEN) {
            vectorStrokePaint.color = argb
            vectorStrokePaint.alpha = (params.opacity * 255f).toInt().coerceIn(25, 255)
            vectorStrokePaint.strokeWidth = (baseWidth * 0.09f).coerceIn(1.0f, 2.8f)
            vectorStrokePaint.pathEffect = null
            vectorStrokePaint.blendMode = toAndroidBlendMode(layerBlendMode)
            val angRad = Math.toRadians(params.tipAngleDeg.toDouble()).toFloat()
            val hx = cos(angRad) * (baseWidth * 0.55f)
            val hy = sin(angRad) * (baseWidth * 0.55f)
            val stepWorld = (baseWidth * params.spacing.coerceIn(0.22f, 0.70f)).coerceAtLeast(4.5f)
            var calls = 0
            var accum = 0f
            for (i in 1 until points.size) {
                val p0 = points[i - 1]
                val p1 = points[i]
                val seg = hypot(p1.x - p0.x, p1.y - p0.y)
                accum += seg
                if (accum >= stepWorld) {
                    accum = 0f
                    canvas.drawLine(p1.x - hx, p1.y - hy, p1.x + hx, p1.y + hy, vectorStrokePaint)
                    calls++
                    if (calls >= 140) break
                }
            }
            return calls.coerceAtLeast(1)
        }

        // 6C. Halftone / Screentone Brush (crisp manga dot pattern via BitmapShader)
        if (tool == BrushTool.HALFTONE_BRUSH) {
            val dotScale = (1.5f - params.grain * 0.8f).coerceIn(0.55f, 1.8f)
            shaderMatrix.setScale(dotScale, dotScale)
            BrushTextureAtlas.halftoneShader.setLocalMatrix(shaderMatrix)
            grainPaint.shader = BrushTextureAtlas.halftoneShader
            grainPaint.colorFilter = tintFilterFor(argb)
            grainPaint.alpha = (params.opacity * 255f).toInt().coerceIn(30, 255)
            grainPaint.strokeWidth = baseWidth.coerceAtLeast(4f)
            grainPaint.blendMode = toAndroidBlendMode(layerBlendMode)
            val path = if (strokeId != null && predicted == null) {
                cachedStrokePaths.getOrPut(strokeId) { buildSmoothPath(points, straight = false) }
            } else {
                reusablePath.apply {
                    reset()
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    if (predicted != null) lineTo(predicted.first, predicted.second)
                }
            }
            canvas.drawPath(path, grainPaint)
            return 1
        }

        // 6D. Noise Shading & Stippling / Splatter (deterministic seeded scatter)
        val stamp = BrushTextureAtlas.stippleStamp
        stampPaint.colorFilter = tintFilterFor(argb)
        stampPaint.xfermode = null
        stampPaint.blendMode = toAndroidBlendMode(layerBlendMode)
        val scatterAmp = params.scatter.coerceIn(0f, 1f) * baseWidth * 0.85f
        val rng = Random(strokeId?.hashCode() ?: 42)
        val zoomCoarsen = if (safeZoom < 0.35f) (0.35f / safeZoom.coerceAtLeast(0.08f)).coerceAtMost(4f) else 1f

        val resampled = getOrResamplePoints(strokeId, points, baseWidth, params.spacing.coerceIn(0.16f, 0.45f), predicted)
        return stampAlongStroke(
            canvas = canvas,
            stamp = stamp,
            points = resampled,
            predicted = predicted,
            baseWidth = baseWidth,
            spacingRatio = params.spacing.coerceIn(0.16f, 0.45f) * zoomCoarsen,
            maxStamps = if (safeZoom < 0.35f) 80 else 650,
        ) { x, y, _, pressure, _, _, _ ->
            val ox = (rng.nextFloat() - 0.5f) * 2f * scatterAmp
            val oy = (rng.nextFloat() - 0.5f) * 2f * scatterAmp
            val radius = (baseWidth * 0.55f * (0.45f + 0.65f * pressure)).coerceAtLeast(3f)
            stampPaint.alpha = (params.opacity * (0.45f + 0.55f * pressure) * 255f).toInt().coerceIn(20, 255)
            val rotDeg = rng.nextFloat() * 360f
            canvas.save()
            canvas.translate(x + ox, y + oy)
            canvas.rotate(rotDeg)
            reusableRect.set(-radius, -radius, radius, radius)
            canvas.drawBitmap(stamp, null, reusableRect, stampPaint)
            canvas.restore()
        }
    }

    private inline fun stampAlongStroke(
        canvas: Canvas,
        stamp: Bitmap,
        points: List<StrokePoint>,
        predicted: Pair<Float, Float>?,
        baseWidth: Float,
        spacingRatio: Float,
        maxStamps: Int,
        drawStamp: (x: Float, y: Float, progress: Float, pressure: Float, rotRad: Float, tangentRad: Float, idx: Int) -> Unit,
    ): Int {
        if (points.size == 1) {
            val p = points[0]
            drawStamp(p.x, p.y, 0.5f, p.p, p.rot, 0f, 0)
            return 1
        }
        var totalLen = 0f
        for (i in 1 until points.size) {
            totalLen += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        val minStep = (totalLen / maxStamps.coerceAtLeast(1)).coerceAtLeast(1.2f)
        val step = (baseWidth * spacingRatio).coerceIn(1.2f, 6.0f).coerceAtLeast(minStep)

        var calls = 0
        var distSinceLast = step
        var traveled = 0f
        val safeTotal = totalLen.coerceAtLeast(1f)

        for (i in 1 until points.size) {
            val p0 = points[i - 1]
            val p1 = points[i]
            val dx = p1.x - p0.x
            val dy = p1.y - p0.y
            val segLen = hypot(dx, dy)
            if (segLen < 0.05f) continue
            val tangent = atan2(dy.toDouble(), dx.toDouble()).toFloat()

            var d = step - distSinceLast
            if (d < 0f) d = 0f
            while (d <= segLen && calls < maxStamps) {
                val frac = (d / segLen).coerceIn(0f, 1f)
                val sx = p0.x + dx * frac
                val sy = p0.y + dy * frac
                val sp = p0.p + (p1.p - p0.p) * frac
                val sr = p0.rot + (p1.rot - p0.rot) * frac
                val prog = ((traveled + d) / safeTotal).coerceIn(0f, 1f)
                drawStamp(sx, sy, prog, sp, sr, tangent, calls)
                calls++
                d += step
            }
            distSinceLast = segLen - (d - step)
            traveled += segLen
            if (calls >= maxStamps) break
        }
        if (predicted != null && calls < maxStamps) {
            val last = points.last()
            val tangent = atan2((predicted.second - last.y).toDouble(), (predicted.first - last.x).toDouble()).toFloat()
            drawStamp(predicted.first, predicted.second, 1f, last.p, last.rot, tangent, calls)
            calls++
        }
        return calls.coerceAtLeast(1)
    }

    private fun getOrBuildPolygonPath(strokeId: String?, points: List<StrokePoint>): Path {
        return if (strokeId != null) {
            cachedStrokePaths.getOrPut(strokeId) {
                Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    close()
                }
            }
        } else {
            reusablePath.apply {
                reset()
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                close()
            }
        }
    }

    private fun buildRibbonPath(points: List<StrokePoint>, baseWidth: Float, params: StrokeBrushParams, tool: BrushTool): Path =
        buildRibbonPathInto(Path(), points, baseWidth, params, tool)

    private fun buildRibbonPathInto(
        target: Path,
        points: List<StrokePoint>,
        baseWidth: Float,
        params: StrokeBrushParams,
        tool: BrushTool,
    ): Path {
        target.reset()
        val edges = ProBrushEngine.buildVariableWidthRibbon(points, baseWidth, params, tool)
        if (edges.size < 2) return target
        target.moveTo(edges[0].leftX, edges[0].leftY)
        for (i in 1 until edges.size) {
            val prev = edges[i - 1]
            val curr = edges[i]
            target.quadTo(prev.leftX, prev.leftY, (prev.leftX + curr.leftX) * 0.5f, (prev.leftY + curr.leftY) * 0.5f)
        }
        target.lineTo(edges.last().leftX, edges.last().leftY)
        target.lineTo(edges.last().rightX, edges.last().rightY)
        for (i in edges.size - 2 downTo 0) {
            val prev = edges[i + 1]
            val curr = edges[i]
            target.quadTo(prev.rightX, prev.rightY, (prev.rightX + curr.rightX) * 0.5f, (prev.rightY + curr.rightY) * 0.5f)
        }
        target.lineTo(edges[0].rightX, edges[0].rightY)
        target.close()
        return target
    }

    private fun buildSmoothPath(points: List<StrokePoint>, straight: Boolean): Path = Path().apply {
        moveTo(points[0].x, points[0].y)
        if (straight) {
            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        } else {
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                quadTo(prev.x, prev.y, (prev.x + curr.x) * 0.5f, (prev.y + curr.y) * 0.5f)
            }
            lineTo(points.last().x, points.last().y)
        }
    }

    private fun lineStyleToEffect(style: LineStyleType): DashPathEffect? = when (style) {
        LineStyleType.SOLID -> null
        LineStyleType.DASHED -> dashEffect
        LineStyleType.DOTTED -> dotEffect
        LineStyleType.DASH_DOT -> dashDotEffect
    }

    companion object {
        fun toAndroidBlendMode(mode: BlendModeType): BlendMode = when (mode) {
            BlendModeType.NORMAL -> BlendMode.SRC_OVER
            BlendModeType.MULTIPLY -> BlendMode.MULTIPLY
            BlendModeType.SCREEN -> BlendMode.SCREEN
            BlendModeType.OVERLAY -> BlendMode.OVERLAY
            BlendModeType.SOFT_LIGHT -> BlendMode.SOFT_LIGHT
            BlendModeType.HARD_LIGHT -> BlendMode.HARD_LIGHT
            BlendModeType.COLOR_DODGE -> BlendMode.COLOR_DODGE
            BlendModeType.COLOR_BURN -> BlendMode.COLOR_BURN
            BlendModeType.LINEAR_BURN -> BlendMode.DARKEN
            BlendModeType.DIFFERENCE -> BlendMode.DIFFERENCE
            BlendModeType.HUE -> BlendMode.HUE
            BlendModeType.SATURATION -> BlendMode.SATURATION
            BlendModeType.COLOR -> BlendMode.COLOR
            BlendModeType.LUMINOSITY -> BlendMode.LUMINOSITY
        }

        fun buildLayerColorMatrixFilter(
            hueShiftDeg: Float,
            saturationScale: Float,
            brightnessShift: Float,
        ): ColorMatrixColorFilter? {
            if (abs(hueShiftDeg) < 0.5f && abs(saturationScale - 1f) < 0.01f && abs(brightnessShift) < 0.01f) {
                return null
            }
            val cm = ColorMatrix()
            if (abs(saturationScale - 1f) >= 0.01f) {
                val sat = ColorMatrix()
                sat.setSaturation(saturationScale.coerceIn(0f, 2.5f))
                cm.postConcat(sat)
            }
            if (abs(brightnessShift) >= 0.01f) {
                val b = brightnessShift.coerceIn(-0.6f, 0.6f) * 255f
                val bright = ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, b,
                        0f, 1f, 0f, 0f, b,
                        0f, 0f, 1f, 0f, b,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
                cm.postConcat(bright)
            }
            if (abs(hueShiftDeg) >= 0.5f) {
                val rad = Math.toRadians(hueShiftDeg.toDouble())
                val cosV = cos(rad).toFloat()
                val sinV = sin(rad).toFloat()
                val lumR = 0.213f; val lumG = 0.715f; val lumB = 0.072f
                val hueMat = ColorMatrix(
                    floatArrayOf(
                        lumR + cosV * (1 - lumR) + sinV * (-lumR), lumG + cosV * (-lumG) + sinV * (-lumG), lumB + cosV * (-lumB) + sinV * (1 - lumB), 0f, 0f,
                        lumR + cosV * (-lumR) + sinV * (0.143f), lumG + cosV * (1 - lumG) + sinV * (0.140f), lumB + cosV * (-lumB) + sinV * (-0.283f), 0f, 0f,
                        lumR + cosV * (-lumR) + sinV * (-(1 - lumR)), lumG + cosV * (-lumG) + sinV * (lumG), lumB + cosV * (1 - lumB) + sinV * (lumB), 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
                cm.postConcat(hueMat)
            }
            return ColorMatrixColorFilter(cm)
        }
    }
}

/**
 * Hardware-accelerated native View rendering the 100% real Live S-Curve Preview
 * using the exact same [ProStrokeRenderer] & [BrushTextureAtlas] as the main canvas!
 */
class LiveBrushPreviewView(context: Context) : View(context) {
    private val renderer = ProStrokeRenderer()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF13151B.toInt() }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1AFFFFFF
        strokeWidth = 1f
    }

    var previewConfig: ToolConfig = ProBrushEngine.defaultToolConfig(BrushTool.FOUNTAIN_PEN)
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        canvas.drawColor(bgPaint.color)
        canvas.drawLine(w * 0.08f, h * 0.5f, w * 0.92f, h * 0.5f, guidePaint)

        val cfg = previewConfig
        val tiltForPreview = if (cfg.params.tiltSensitivity > 0.4f) 0.72f else 0.12f
        val pts = ProBrushEngine.generatePreviewSCurvePoints(w, h, sampleCount = 56, tiltRadians = tiltForPreview)
        // Scale preview width cleanly so even 80px watercolor fits nicely inside the preview card
        val displayWidth = cfg.thickness.coerceIn(1.5f, (h * 0.42f).coerceAtLeast(14f))
        renderer.renderStroke(
            canvas = canvas,
            strokeId = null,
            points = pts,
            predicted = null,
            tool = cfg.tool,
            colorHex = cfg.colorHex,
            baseWidth = displayWidth,
            rawParams = cfg.params,
            shapeType = ShapeType.FREEHAND,
            safeZoom = 1.0f,
            layerBlendMode = BlendModeType.NORMAL,
            isDarkCanvas = true,
        )
    }
}
