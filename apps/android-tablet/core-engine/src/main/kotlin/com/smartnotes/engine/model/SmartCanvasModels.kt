package com.smartnotes.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class DocumentMode {
    @SerialName("notebook") NOTEBOOK,
    @SerialName("sketch") SKETCH,
    @SerialName("drawing") DRAWING,
}

@Serializable
enum class SketchSubMode {
    @SerialName("artsy") ARTSY,
    @SerialName("engineering") ENGINEERING,
}

@Serializable
enum class BrushTool {
    // Cat 1: Writing & Calligraphy
    @SerialName("ballpoint_pen") BALLPOINT_PEN,
    @SerialName("gel_pen") GEL_PEN,
    @SerialName("fountain_pen") FOUNTAIN_PEN,
    @SerialName("calligraphy_pen") CALLIGRAPHY_PEN,
    @SerialName("flat_italic_nib") FLAT_ITALIC_NIB,
    @SerialName("brush_lettering") BRUSH_LETTERING,

    // Cat 2: Pencils & Charcoal
    @SerialName("mechanical_pencil") MECHANICAL_PENCIL,
    @SerialName("graphite_pencil") GRAPHITE_PENCIL,
    @SerialName("soft_shading_6b") SOFT_SHADING_6B,
    @SerialName("charcoal_pencil") CHARCOAL_PENCIL,
    @SerialName("compressed_charcoal") COMPRESSED_CHARCOAL,
    @SerialName("pastel_brush") PASTEL_BRUSH,

    // Cat 3: Markers & Highlighters
    @SerialName("highlighter") HIGHLIGHTER,
    @SerialName("alcohol_marker") ALCOHOL_MARKER,
    @SerialName("alcohol_brush_marker") ALCOHOL_BRUSH_MARKER,
    @SerialName("posca_paint_marker") POSCA_PAINT_MARKER,

    // Cat 4: Inking & Illustration
    @SerialName("inking_gpen") INKING_GPEN,
    @SerialName("fineliner") FINELINER,
    @SerialName("dry_ink_pen") DRY_INK_PEN,
    @SerialName("sumi_ink_brush") SUMI_INK_BRUSH,

    // Cat 5: Wet & Traditional Paint
    @SerialName("watercolor_brush") WATERCOLOR_BRUSH,
    @SerialName("watercolor_wash") WATERCOLOR_WASH,
    @SerialName("gouache_flat") GOUACHE_FLAT,
    @SerialName("oil_impasto") OIL_IMPASTO,
    @SerialName("palette_knife") PALETTE_KNIFE,

    // Cat 6: Airbrush & Light
    @SerialName("airbrush") AIRBRUSH,
    @SerialName("hard_airbrush") HARD_AIRBRUSH,
    @SerialName("neon_light_pen") NEON_LIGHT_PEN,

    // Cat 7: Technical, CAD & Hatching
    @SerialName("technical_pen") TECHNICAL_PEN,
    @SerialName("construction_line") CONSTRUCTION_LINE,
    @SerialName("dashed_pen") DASHED_PEN,
    @SerialName("hatching_pen") HATCHING_PEN,
    @SerialName("callout_arrow") CALLOUT_ARROW,
    @SerialName("dimension_tool") DIMENSION_TOOL,

    // Cat 8: Textures, Blend & Erasers
    @SerialName("halftone_brush") HALFTONE_BRUSH,
    @SerialName("noise_shading_brush") NOISE_SHADING_BRUSH,
    @SerialName("stippling_splatter") STIPPLING_SPLATTER,
    @SerialName("smudge_blend") SMUDGE_BLEND,
    @SerialName("eraser_stroke") ERASER_STROKE,
    @SerialName("eraser_partial") ERASER_PARTIAL,
    @SerialName("kneaded_eraser") KNEADED_ERASER,

    // Specialized Vector / Fill / Selection / Utility Tools
    @SerialName("flood_fill") FLOOD_FILL,
    @SerialName("bezier_pen") BEZIER_PEN,
    @SerialName("gradient_tool") GRADIENT_TOOL,
    @SerialName("liquify_tool") LIQUIFY_TOOL,
    @SerialName("semantic_lasso") SEMANTIC_LASSO,
    @SerialName("marquee_rect") MARQUEE_RECT,
    @SerialName("magic_wand") MAGIC_WAND,
    @SerialName("smart_tape") SMART_TAPE,
    @SerialName("text_tool") TEXT_TOOL,
    @SerialName("laser_pointer") LASER_POINTER,
    @SerialName("hand_pan") HAND_PAN,
}

@Serializable
enum class LineStyleType(val labelRo: String) {
    @SerialName("solid") SOLID("Continuă"),
    @SerialName("dashed") DASHED("Întreruptă"),
    @SerialName("dotted") DOTTED("Punctată"),
    @SerialName("dash_dot") DASH_DOT("Axă (-·-)"),
}

@Serializable
enum class PencilHardness(val label: String, val darkness: Float, val grainBias: Float) {
    @SerialName("2h") H2("2H", 0.52f, 0.85f),
    @SerialName("hb") HB("HB", 0.74f, 0.72f),
    @SerialName("2b") B2("2B", 0.90f, 0.62f),
    @SerialName("6b") B6("6B", 1.00f, 0.52f),
}

@Serializable
data class StrokeBrushParams(
    val brushId: String = "",
    val opacity: Float = 1.0f,
    val pressureSensitivity: Float = 0.65f,
    val tiltSensitivity: Float = 0.50f,
    val tipSize: Float = 4f,
    val wetness: Float = 0.0f,
    val softness: Float = 0.0f,
    val grain: Float = 0.0f,
    val tipAngleDeg: Float = 35f,
    val flow: Float = 1.0f,
    val stabilizer: Float = 0.25f,
    val colorMix: Float = 0.0f,
    val lineStyle: LineStyleType = LineStyleType.SOLID,
    val hardness: PencilHardness = PencilHardness.HB,
    val taperStart: Float = 0.0f,
    val taperEnd: Float = 0.0f,
    val spacing: Float = 0.22f,
    val scatter: Float = 0.0f,
    val autoStraighten: Boolean = false,
    val eraseHighlighterOnly: Boolean = false,
)

@Serializable
enum class PageOrientation {
    @SerialName("portrait") PORTRAIT,
    @SerialName("landscape") LANDSCAPE,
}

@Serializable
enum class BlendModeType(val labelRo: String) {
    @SerialName("normal") NORMAL("Normal"),
    @SerialName("multiply") MULTIPLY("Multiply"),
    @SerialName("screen") SCREEN("Screen"),
    @SerialName("overlay") OVERLAY("Overlay"),
    @SerialName("soft_light") SOFT_LIGHT("Soft Light"),
    @SerialName("hard_light") HARD_LIGHT("Hard Light"),
    @SerialName("color_dodge") COLOR_DODGE("Color Dodge"),
    @SerialName("color_burn") COLOR_BURN("Color Burn"),
    @SerialName("linear_burn") LINEAR_BURN("Linear Burn"),
    @SerialName("difference") DIFFERENCE("Difference"),
    @SerialName("hue") HUE("Hue"),
    @SerialName("saturation") SATURATION("Saturation"),
    @SerialName("color") COLOR("Color"),
    @SerialName("luminosity") LUMINOSITY("Luminosity"),
}

@Serializable
enum class PressureCurve {
    @SerialName("linear") LINEAR,
    @SerialName("logarithmic") LOGARITHMIC,
    @SerialName("exponential") EXPONENTIAL,
}

@Serializable
enum class LayerKind {
    @SerialName("ink") INK,
    @SerialName("document_background") DOCUMENT_BACKGROUND,
    @SerialName("ai_notes") AI_NOTES,
    @SerialName("portal") PORTAL,
    @SerialName("smart_tape") SMART_TAPE,
    @SerialName("grid") GRID,
}

@Serializable
enum class PageTemplate {
    @SerialName("blank") BLANK,
    @SerialName("lined") LINED,
    @SerialName("grid") GRID,
    @SerialName("dotted") DOTTED,
    @SerialName("cornell") CORNELL,
    @SerialName("music") MUSIC,
    @SerialName("isometric_30") ISOMETRIC_30,
    @SerialName("custom") CUSTOM,
}

@Serializable
data class BoundingBox(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
) {
    val width: Float get() = maxX - minX
    val height: Float get() = maxY - minY
    val area: Float get() = max(0f, width) * max(0f, height)
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f

    fun intersects(other: BoundingBox): Boolean =
        minX <= other.maxX && maxX >= other.minX && minY <= other.maxY && maxY >= other.minY

    fun contains(x: Float, y: Float): Boolean =
        x in minX..maxX && y in minY..maxY

    fun expandBy(padding: Float): BoundingBox =
        BoundingBox(minX - padding, minY - padding, maxX + padding, maxY + padding)

    fun union(other: BoundingBox): BoundingBox = BoundingBox(
        minX = min(minX, other.minX),
        minY = min(minY, other.minY),
        maxX = max(maxX, other.maxX),
        maxY = max(maxY, other.maxY),
    )

    companion object {
        fun fromPoints(points: List<StrokePoint>): BoundingBox {
            require(points.isNotEmpty()) { "Cannot compute BoundingBox for empty points" }
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (pt in points) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
            }
            return BoundingBox(minX, minY, maxX, maxY)
        }
    }
}

/**
 * Canonical normalized parametric stroke sample matching @smart-notes/shared-schema.
 * Captures Xiaomi Focus Pen Pro 16,384 pressure levels, tilt altitude, barrel roll, and delta time.
 */
@Serializable
data class StrokePoint(
    val x: Float,
    val y: Float,
    val p: Float,
    val tilt: Float,
    val rot: Float,
    val dt: Long,
)

@Serializable
enum class ShapeType {
    @SerialName("freehand") FREEHAND,
    @SerialName("line") LINE,
    @SerialName("arrow") ARROW,
    @SerialName("circle") CIRCLE,
    @SerialName("ellipse") ELLIPSE,
    @SerialName("triangle") TRIANGLE,
    @SerialName("rectangle") RECTANGLE,
    @SerialName("square") SQUARE,
    @SerialName("polygon") POLYGON,
    @SerialName("arc") ARC,
}

@Serializable
data class VectorStroke(
    @SerialName("stroke_id") val strokeId: String,
    @SerialName("layer_id") val layerId: String,
    val tool: BrushTool,
    val color: String, // #RRGGBBAA
    @SerialName("base_width") val baseWidth: Float,
    @SerialName("blend_mode") val blendMode: BlendModeType = BlendModeType.NORMAL,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("audio_offset_ms") val audioOffsetMs: Long? = null,
    val bbox: BoundingBox,
    val points: List<StrokePoint>,
    val pageIndex: Int? = null,
    @SerialName("shape_type") val shapeType: ShapeType = ShapeType.FREEHAND,
    @SerialName("brush_params") val brushParams: StrokeBrushParams? = null,
    @SerialName("is_eraser_mask") val isEraserMask: Boolean = false,
    @SerialName("eraser_softness") val eraserSoftness: Float = 0f,
    @SerialName("order_index") val orderIndex: Long = createdAt,
) {
    val isSharpPolygon: Boolean
        get() = shapeType == ShapeType.TRIANGLE ||
            shapeType == ShapeType.RECTANGLE ||
            shapeType == ShapeType.SQUARE ||
            shapeType == ShapeType.POLYGON
}

@Serializable
data class CanvasLayer(
    @SerialName("layer_id") val layerId: String,
    val name: String,
    val kind: LayerKind = LayerKind.INK,
    val order: Int = 0,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val opacity: Float = 1.0f,
    @SerialName("blend_mode") val blendMode: BlendModeType = BlendModeType.NORMAL,
    @SerialName("alpha_lock") val alphaLock: Boolean = false,
    @SerialName("clipping_mask") val clippingMask: Boolean = false,
    @SerialName("is_reference_layer") val isReferenceLayer: Boolean = false,
    val hueShiftDeg: Float = 0f,
    val saturationScale: Float = 1f,
    val brightnessShift: Float = 0f,
    val blurRadiusPx: Float = 0f,
    val groupName: String? = null,
)

@Serializable
data class CanvasScene(
    val id: String,
    val name: String,
    val sortOrder: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    val bounds: BoundingBox get() = BoundingBox(x, y, x + width, y + height)
}

@Serializable
data class CameraViewport(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val zoom: Float = 1.0f,
) {
    fun screenToWorld(screenX: Float, screenY: Float): Pair<Float, Float> =
        ((screenX - offsetX) / zoom) to ((screenY - offsetY) / zoom)

    fun worldToScreen(worldX: Float, worldY: Float): Pair<Float, Float> =
        (worldX * zoom + offsetX) to (worldY * zoom + offsetY)

    fun visibleWorldBounds(viewportWidthPx: Float, viewportHeightPx: Float): BoundingBox {
        val (left, top) = screenToWorld(0f, 0f)
        val (right, bottom) = screenToWorld(viewportWidthPx, viewportHeightPx)
        return BoundingBox(left, top, right, bottom)
    }
}
