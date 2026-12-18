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
    // Notebook brushes
    @SerialName("fountain_pen") FOUNTAIN_PEN,
    @SerialName("ballpoint_pen") BALLPOINT_PEN,
    @SerialName("technical_pen") TECHNICAL_PEN,
    @SerialName("highlighter") HIGHLIGHTER,
    // Sketch (Artsy) brushes
    @SerialName("graphite_pencil") GRAPHITE_PENCIL,
    @SerialName("charcoal_pencil") CHARCOAL_PENCIL,
    @SerialName("mechanical_pencil") MECHANICAL_PENCIL,
    @SerialName("fineliner") FINELINER,
    @SerialName("alcohol_marker") ALCOHOL_MARKER,
    @SerialName("hatching_pen") HATCHING_PEN,
    @SerialName("kneaded_eraser") KNEADED_ERASER,
    // Sketch (Engineering) brushes
    @SerialName("construction_line") CONSTRUCTION_LINE,
    @SerialName("callout_arrow") CALLOUT_ARROW,
    // Drawing & Illustration brushes
    @SerialName("watercolor_brush") WATERCOLOR_BRUSH,
    @SerialName("oil_impasto") OIL_IMPASTO,
    @SerialName("airbrush") AIRBRUSH,
    @SerialName("inking_gpen") INKING_GPEN,
    @SerialName("pastel_brush") PASTEL_BRUSH,
    @SerialName("smudge_blend") SMUDGE_BLEND,
    @SerialName("flood_fill") FLOOD_FILL,
    @SerialName("bezier_pen") BEZIER_PEN,
    // Legacy & shared tools
    @SerialName("calligraphy_pen") CALLIGRAPHY_PEN,
    @SerialName("dashed_pen") DASHED_PEN,
    @SerialName("eraser_stroke") ERASER_STROKE,
    @SerialName("eraser_partial") ERASER_PARTIAL,
    @SerialName("semantic_lasso") SEMANTIC_LASSO,
    @SerialName("smart_tape") SMART_TAPE,
    @SerialName("text_tool") TEXT_TOOL,
    @SerialName("laser_pointer") LASER_POINTER,
    @SerialName("hand_pan") HAND_PAN,
}

@Serializable
enum class PageOrientation {
    @SerialName("portrait") PORTRAIT,
    @SerialName("landscape") LANDSCAPE,
}

@Serializable
enum class BlendModeType {
    @SerialName("normal") NORMAL,
    @SerialName("multiply") MULTIPLY,
    @SerialName("screen") SCREEN,
    @SerialName("overlay") OVERLAY,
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
