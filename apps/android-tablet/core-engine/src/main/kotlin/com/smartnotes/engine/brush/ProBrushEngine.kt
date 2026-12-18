package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.LineStyleType
import com.smartnotes.engine.model.PencilHardness
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class BrushRenderEngine(val labelRo: String) {
    VECTOR_RIBBON("VectorRibbon"),
    GRAIN_TEXTURE("GrainTexture"),
    WET_PIGMENT_STAMP("WetPigmentStamp"),
    GAUSSIAN_SOFT_STAMP("GaussianSoftStamp"),
    BRISTLE_SMUDGE("BristleSmudge"),
    PATTERN_STAMP("PatternStamp"),
}

enum class BrushCategory(val titleRo: String) {
    WRITING_CALLIGRAPHY("1. Scriere & Caligrafie"),
    PENCILS_CHARCOAL("2. Creioane & Cărbune"),
    MARKERS_HIGHLIGHTERS("3. Markere & Evidențiatoare"),
    INKING_ILLUSTRATION("4. Inking & Ilustrație"),
    WET_TRADITIONAL_PAINT("5. Pictură Umedă & Tradițională"),
    AIRBRUSH_LIGHT("6. Aerograf & Lumină"),
    TECHNICAL_CAD_HATCHING("7. Tehnic, CAD & Hașură"),
    TEXTURES_BLEND_ERASER("8. Texturi, Blend & Gumă"),
}

enum class BrushPopoverFamily {
    BALLPOINT_GEL,
    TECHNICAL_CAD,
    FOUNTAIN_CALLIGRAPHY,
    GRAPHITE_PENCIL,
    CHARCOAL_PASTEL,
    CHISEL_MARKER,
    WATERCOLOR_WET,
    AIRBRUSH_GLOW,
    OIL_BRISTLE,
    SMUDGE_BLENDER,
    ERASER,
}

enum class ToolIconShape {
    BALLPOINT,
    GEL_PEN,
    FOUNTAIN_NIB,
    CALLIGRAPHY_FLAT,
    BRUSH_PEN,
    MECHANICAL_PENCIL,
    WOOD_PENCIL,
    CHARCOAL_STICK,
    HIGHLIGHTER_CHISEL,
    MARKER_CHISEL,
    FINELINER,
    GPEN_NIB,
    WATERCOLOR_BRUSH,
    OIL_BRUSH,
    PALETTE_KNIFE,
    AIRBRUSH_NOZZLE,
    NEON_WAND,
    TECHNICAL_RULER_PEN,
    SPRAY_TEXTURE,
    SMUDGE_FINGER,
    ERASER_BLOCK,
    LASSO_LOOP,
    SMART_TAPE_ROLL,
    DIMENSION_CALIPER,
    FLOOD_BUCKET,
    BEZIER_NIB,
    HAND_TOOL,
}

data class ProBrushDefinition(
    val number: Int, // 1..36
    val id: String,
    val tool: BrushTool,
    val nameRo: String,
    val nameEn: String,
    val category: BrushCategory,
    val renderEngine: BrushRenderEngine,
    val popoverFamily: BrushPopoverFamily,
    val iconShape: ToolIconShape,
    val defaultColorHex: String,
    val minThickness: Float,
    val maxThickness: Float,
    val defaultThickness: Float,
    val defaultParams: StrokeBrushParams,
    val blendMode: BlendModeType = BlendModeType.NORMAL,
    val allowedModes: Set<DocumentMode> = setOf(DocumentMode.NOTEBOOK, DocumentMode.SKETCH, DocumentMode.DRAWING),
)

/**
 * Independent per-tool configuration stored in Map<BrushTool, ToolConfig> and persisted in Room DB.
 */
data class ToolConfig(
    val tool: BrushTool,
    val colorHex: String,
    val thickness: Float,
    val params: StrokeBrushParams,
    val blendMode: BlendModeType = BlendModeType.NORMAL,
)

data class RibbonEdgePoint(
    val leftX: Float,
    val leftY: Float,
    val rightX: Float,
    val rightY: Float,
    val halfWidth: Float,
)

/**
 * Modular Pro Studio Brush Engine & Complete 36-Brush Catalog across 8 Categories and 6 Rendering Engines.
 */
object ProBrushEngine {

    val ALL_36_BRUSHES: List<ProBrushDefinition> = listOf(
        // === Cat. 1 — Scriere & Caligrafie (1..6) ===
        ProBrushDefinition(
            number = 1, id = "ballpoint_pen", tool = BrushTool.BALLPOINT_PEN,
            nameRo = "Pix (Ballpoint)", nameEn = "Ballpoint Pen",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.BALLPOINT_GEL,
            iconShape = ToolIconShape.BALLPOINT,
            defaultColorHex = "#F8FAFCFF", minThickness = 1f, maxThickness = 20f, defaultThickness = 3.0f,
            defaultParams = StrokeBrushParams("ballpoint_pen", opacity = 0.96f, pressureSensitivity = 0.18f, stabilizer = 0.25f, taperStart = 0.15f, taperEnd = 0.18f),
        ),
        ProBrushDefinition(
            number = 2, id = "gel_pen", tool = BrushTool.GEL_PEN,
            nameRo = "Pix Gel", nameEn = "Gel Pen",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.BALLPOINT_GEL,
            iconShape = ToolIconShape.GEL_PEN,
            defaultColorHex = "#38BDF8FF", minThickness = 1f, maxThickness = 20f, defaultThickness = 3.6f,
            defaultParams = StrokeBrushParams("gel_pen", opacity = 1.0f, pressureSensitivity = 0.22f, stabilizer = 0.32f, taperStart = 0.1f, taperEnd = 0.15f),
        ),
        ProBrushDefinition(
            number = 3, id = "fountain_pen", tool = BrushTool.FOUNTAIN_PEN,
            nameRo = "Stilou (Fountain)", nameEn = "Fountain Pen",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY,
            iconShape = ToolIconShape.FOUNTAIN_NIB,
            defaultColorHex = "#3B82F6FF", minThickness = 2f, maxThickness = 40f, defaultThickness = 8.0f,
            defaultParams = StrokeBrushParams("fountain_pen", opacity = 1.0f, pressureSensitivity = 0.78f, tipSize = 3f, tipAngleDeg = 38f, stabilizer = 0.35f, taperStart = 0.35f, taperEnd = 0.45f),
        ),
        ProBrushDefinition(
            number = 4, id = "monoline_calligraphy", tool = BrushTool.CALLIGRAPHY_PEN,
            nameRo = "Caligrafie Monoline", nameEn = "Monoline Calligraphy",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY,
            iconShape = ToolIconShape.FOUNTAIN_NIB,
            defaultColorHex = "#A78BFAFF", minThickness = 2f, maxThickness = 40f, defaultThickness = 6.5f,
            defaultParams = StrokeBrushParams("monoline_calligraphy", opacity = 1.0f, pressureSensitivity = 0.35f, tipSize = 2f, stabilizer = 0.55f, taperStart = 0.2f, taperEnd = 0.25f),
        ),
        ProBrushDefinition(
            number = 5, id = "flat_italic_nib", tool = BrushTool.FLAT_ITALIC_NIB,
            nameRo = "Peniță Lată Italic", nameEn = "Flat Italic / Broad Nib",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY,
            iconShape = ToolIconShape.CALLIGRAPHY_FLAT,
            defaultColorHex = "#E2E8F0FF", minThickness = 4f, maxThickness = 40f, defaultThickness = 14.0f,
            defaultParams = StrokeBrushParams("flat_italic_nib", opacity = 1.0f, pressureSensitivity = 0.55f, tipSize = 8f, tipAngleDeg = 42f, stabilizer = 0.40f, taperStart = 0.1f, taperEnd = 0.15f),
        ),
        ProBrushDefinition(
            number = 6, id = "brush_lettering", tool = BrushTool.BRUSH_LETTERING,
            nameRo = "Brush Lettering (Tombow)", nameEn = "Brush Lettering Pen",
            category = BrushCategory.WRITING_CALLIGRAPHY,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY,
            iconShape = ToolIconShape.BRUSH_PEN,
            defaultColorHex = "#EC4899FF", minThickness = 3f, maxThickness = 40f, defaultThickness = 12.0f,
            defaultParams = StrokeBrushParams("brush_lettering", opacity = 0.96f, pressureSensitivity = 0.92f, tipSize = 4f, stabilizer = 0.45f, taperStart = 0.5f, taperEnd = 0.6f),
        ),

        // === Cat. 2 — Creioane & Cărbune (7..12) ===
        ProBrushDefinition(
            number = 7, id = "mechanical_pencil", tool = BrushTool.MECHANICAL_PENCIL,
            nameRo = "Creion Mecanic (0.5mm)", nameEn = "Mechanical Pencil",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.GRAPHITE_PENCIL,
            iconShape = ToolIconShape.MECHANICAL_PENCIL,
            defaultColorHex = "#CBD5E1FF", minThickness = 1f, maxThickness = 12f, defaultThickness = 2.2f,
            defaultParams = StrokeBrushParams("mechanical_pencil", opacity = 0.86f, pressureSensitivity = 0.35f, tiltSensitivity = 0.25f, grain = 0.48f, hardness = PencilHardness.H2, stabilizer = 0.20f),
        ),
        ProBrushDefinition(
            number = 8, id = "graphite_pencil", tool = BrushTool.GRAPHITE_PENCIL,
            nameRo = "Creion Grafit", nameEn = "Graphite Pencil",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.GRAPHITE_PENCIL,
            iconShape = ToolIconShape.WOOD_PENCIL,
            defaultColorHex = "#EF4444FF", minThickness = 1f, maxThickness = 20f, defaultThickness = 4.0f,
            defaultParams = StrokeBrushParams("graphite_pencil", opacity = 0.84f, pressureSensitivity = 0.68f, tiltSensitivity = 0.90f, grain = 0.78f, hardness = PencilHardness.HB, stabilizer = 0.14f),
        ),
        ProBrushDefinition(
            number = 9, id = "soft_shading_6b", tool = BrushTool.SOFT_SHADING_6B,
            nameRo = "Creion 6B Umbre", nameEn = "6B Soft Shading Pencil",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.GRAPHITE_PENCIL,
            iconShape = ToolIconShape.WOOD_PENCIL,
            defaultColorHex = "#94A3B8FF", minThickness = 2f, maxThickness = 28f, defaultThickness = 8.5f,
            defaultParams = StrokeBrushParams("soft_shading_6b", opacity = 0.82f, pressureSensitivity = 0.82f, tiltSensitivity = 1.0f, grain = 0.86f, hardness = PencilHardness.B6, stabilizer = 0.10f),
        ),
        ProBrushDefinition(
            number = 10, id = "charcoal_stick", tool = BrushTool.CHARCOAL_PENCIL,
            nameRo = "Cărbune Natural", nameEn = "Charcoal Stick",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.CHARCOAL_STICK,
            defaultColorHex = "#E2E8F0FF", minThickness = 4f, maxThickness = 50f, defaultThickness = 14.0f,
            defaultParams = StrokeBrushParams("charcoal_stick", opacity = 0.82f, pressureSensitivity = 0.85f, tiltSensitivity = 0.95f, grain = 0.94f, stabilizer = 0.10f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 11, id = "compressed_charcoal", tool = BrushTool.COMPRESSED_CHARCOAL,
            nameRo = "Cărbune Presat / Conté", nameEn = "Compressed Charcoal / Conté",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.CHARCOAL_STICK,
            defaultColorHex = "#D97706FF", minThickness = 4f, maxThickness = 50f, defaultThickness = 12.0f,
            defaultParams = StrokeBrushParams("compressed_charcoal", opacity = 0.90f, pressureSensitivity = 0.78f, tiltSensitivity = 0.88f, grain = 0.88f, stabilizer = 0.12f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 12, id = "oil_pastel", tool = BrushTool.PASTEL_BRUSH,
            nameRo = "Pastel Uleios / Ceară", nameEn = "Oil Pastel / Wax Crayon",
            category = BrushCategory.PENCILS_CHARCOAL,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.CHARCOAL_STICK,
            defaultColorHex = "#F59E0BFF", minThickness = 6f, maxThickness = 50f, defaultThickness = 18.0f,
            defaultParams = StrokeBrushParams("oil_pastel", opacity = 0.88f, pressureSensitivity = 0.72f, tiltSensitivity = 0.85f, grain = 0.92f, colorMix = 0.25f, stabilizer = 0.12f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),

        // === Cat. 3 — Markere & Evidențiatoare (13..16) ===
        ProBrushDefinition(
            number = 13, id = "smart_highlighter", tool = BrushTool.HIGHLIGHTER,
            nameRo = "Evidențiator Smart", nameEn = "Smart Highlighter",
            category = BrushCategory.MARKERS_HIGHLIGHTERS,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.CHISEL_MARKER,
            iconShape = ToolIconShape.HIGHLIGHTER_CHISEL,
            defaultColorHex = "#FDE047FF", minThickness = 8f, maxThickness = 60f, defaultThickness = 24.0f,
            defaultParams = StrokeBrushParams("smart_highlighter", opacity = 0.38f, pressureSensitivity = 0.05f, tipAngleDeg = 28f, stabilizer = 0.45f, autoStraighten = false),
            blendMode = BlendModeType.MULTIPLY,
        ),
        ProBrushDefinition(
            number = 14, id = "alcohol_marker_chisel", tool = BrushTool.ALCOHOL_MARKER,
            nameRo = "Marker Alcool Teșit (Copic)", nameEn = "Alcohol Marker Chisel",
            category = BrushCategory.MARKERS_HIGHLIGHTERS,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.CHISEL_MARKER,
            iconShape = ToolIconShape.MARKER_CHISEL,
            defaultColorHex = "#34D399FF", minThickness = 8f, maxThickness = 60f, defaultThickness = 18.0f,
            defaultParams = StrokeBrushParams("alcohol_marker_chisel", opacity = 0.56f, pressureSensitivity = 0.15f, tipAngleDeg = 35f, stabilizer = 0.30f),
            blendMode = BlendModeType.MULTIPLY,
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 15, id = "alcohol_marker_brush", tool = BrushTool.ALCOHOL_BRUSH_MARKER,
            nameRo = "Marker Alcool Pensulă", nameEn = "Alcohol Marker Brush Tip",
            category = BrushCategory.MARKERS_HIGHLIGHTERS,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.CHISEL_MARKER,
            iconShape = ToolIconShape.BRUSH_PEN,
            defaultColorHex = "#FB7185FF", minThickness = 6f, maxThickness = 55f, defaultThickness = 15.0f,
            defaultParams = StrokeBrushParams("alcohol_marker_brush", opacity = 0.62f, pressureSensitivity = 0.76f, tipAngleDeg = 20f, taperStart = 0.35f, taperEnd = 0.45f, stabilizer = 0.32f),
            blendMode = BlendModeType.MULTIPLY,
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 16, id = "posca_paint_marker", tool = BrushTool.POSCA_PAINT_MARKER,
            nameRo = "Marker Acrilic (Posca)", nameEn = "Posca / Acrylic Paint Marker",
            category = BrushCategory.MARKERS_HIGHLIGHTERS,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.CHISEL_MARKER,
            iconShape = ToolIconShape.MARKER_CHISEL,
            defaultColorHex = "#F97316FF", minThickness = 6f, maxThickness = 50f, defaultThickness = 14.0f,
            defaultParams = StrokeBrushParams("posca_paint_marker", opacity = 1.0f, pressureSensitivity = 0.10f, tipAngleDeg = 0f, stabilizer = 0.38f),
            blendMode = BlendModeType.NORMAL,
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),

        // === Cat. 4 — Inking & Ilustrație (17..20) ===
        ProBrushDefinition(
            number = 17, id = "inking_gpen", tool = BrushTool.INKING_GPEN,
            nameRo = "G-Pen (Manga / Comic)", nameEn = "G-Pen Inker",
            category = BrushCategory.INKING_ILLUSTRATION,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY,
            iconShape = ToolIconShape.GPEN_NIB,
            defaultColorHex = "#F8FAFCFF", minThickness = 2f, maxThickness = 36f, defaultThickness = 7.5f,
            defaultParams = StrokeBrushParams("inking_gpen", opacity = 1.0f, pressureSensitivity = 0.95f, tipSize = 2f, stabilizer = 0.42f, taperStart = 0.55f, taperEnd = 0.65f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 18, id = "fineliner_micron", tool = BrushTool.FINELINER,
            nameRo = "Fineliner / Micron", nameEn = "Technical Fineliner",
            category = BrushCategory.INKING_ILLUSTRATION,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.TECHNICAL_CAD,
            iconShape = ToolIconShape.FINELINER,
            defaultColorHex = "#E2E8F0FF", minThickness = 0.5f, maxThickness = 12f, defaultThickness = 2.4f,
            defaultParams = StrokeBrushParams("fineliner_micron", opacity = 1.0f, pressureSensitivity = 0.0f, stabilizer = 0.35f, lineStyle = LineStyleType.SOLID),
        ),
        ProBrushDefinition(
            number = 19, id = "dry_ink_pen", tool = BrushTool.DRY_INK_PEN,
            nameRo = "Tuș Uscat (Dry Ink)", nameEn = "Dry Ink / Rough Inker",
            category = BrushCategory.INKING_ILLUSTRATION,
            renderEngine = BrushRenderEngine.GRAIN_TEXTURE,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.GPEN_NIB,
            defaultColorHex = "#F1F5F9FF", minThickness = 3f, maxThickness = 34f, defaultThickness = 8.0f,
            defaultParams = StrokeBrushParams("dry_ink_pen", opacity = 0.96f, pressureSensitivity = 0.85f, tiltSensitivity = 0.45f, grain = 0.72f, taperStart = 0.35f, taperEnd = 0.45f, stabilizer = 0.25f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 20, id = "sumi_ink_brush", tool = BrushTool.SUMI_INK_BRUSH,
            nameRo = "Pensulă Tuș Sumi", nameEn = "Sumi / Japanese Ink Brush",
            category = BrushCategory.INKING_ILLUSTRATION,
            renderEngine = BrushRenderEngine.BRISTLE_SMUDGE,
            popoverFamily = BrushPopoverFamily.OIL_BRISTLE,
            iconShape = ToolIconShape.BRUSH_PEN,
            defaultColorHex = "#F8FAFCFF", minThickness = 4f, maxThickness = 48f, defaultThickness = 14.0f,
            defaultParams = StrokeBrushParams("sumi_ink_brush", opacity = 0.94f, pressureSensitivity = 0.92f, tiltSensitivity = 0.55f, grain = 0.55f, colorMix = 0.12f, taperStart = 0.45f, taperEnd = 0.60f, spacing = 0.14f, stabilizer = 0.30f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),

        // === Cat. 5 — Pictură Umedă & Tradițională (21..25) ===
        ProBrushDefinition(
            number = 21, id = "wet_watercolor", tool = BrushTool.WATERCOLOR_BRUSH,
            nameRo = "Acuarelă Umedă", nameEn = "Wet Watercolor Brush",
            category = BrushCategory.WET_TRADITIONAL_PAINT,
            renderEngine = BrushRenderEngine.WET_PIGMENT_STAMP,
            popoverFamily = BrushPopoverFamily.WATERCOLOR_WET,
            iconShape = ToolIconShape.WATERCOLOR_BRUSH,
            defaultColorHex = "#2DD4BFFF", minThickness = 5f, maxThickness = 80f, defaultThickness = 26.0f,
            defaultParams = StrokeBrushParams("wet_watercolor", opacity = 0.64f, pressureSensitivity = 0.88f, wetness = 0.78f, grain = 0.62f, flow = 0.72f, taperStart = 0.45f, taperEnd = 0.65f, spacing = 0.16f, stabilizer = 0.35f),
            blendMode = BlendModeType.MULTIPLY,
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 22, id = "watercolor_wash", tool = BrushTool.WATERCOLOR_WASH,
            nameRo = "Laviu Acuarelă (Wash)", nameEn = "Watercolor Wash",
            category = BrushCategory.WET_TRADITIONAL_PAINT,
            renderEngine = BrushRenderEngine.WET_PIGMENT_STAMP,
            popoverFamily = BrushPopoverFamily.WATERCOLOR_WET,
            iconShape = ToolIconShape.WATERCOLOR_BRUSH,
            defaultColorHex = "#38BDF8FF", minThickness = 12f, maxThickness = 100f, defaultThickness = 44.0f,
            defaultParams = StrokeBrushParams("watercolor_wash", opacity = 0.42f, pressureSensitivity = 0.65f, wetness = 0.92f, grain = 0.50f, flow = 0.52f, taperStart = 0.25f, taperEnd = 0.35f, spacing = 0.20f, stabilizer = 0.35f),
            blendMode = BlendModeType.MULTIPLY,
            allowedModes = setOf(DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 23, id = "gouache_flat", tool = BrushTool.GOUACHE_FLAT,
            nameRo = "Guașă Pensulă Plată", nameEn = "Gouache Flat Brush",
            category = BrushCategory.WET_TRADITIONAL_PAINT,
            renderEngine = BrushRenderEngine.BRISTLE_SMUDGE,
            popoverFamily = BrushPopoverFamily.OIL_BRISTLE,
            iconShape = ToolIconShape.OIL_BRUSH,
            defaultColorHex = "#C084FCFF", minThickness = 6f, maxThickness = 72f, defaultThickness = 22.0f,
            defaultParams = StrokeBrushParams("gouache_flat", opacity = 0.94f, pressureSensitivity = 0.70f, tiltSensitivity = 0.45f, colorMix = 0.35f, tipAngleDeg = 20f, spacing = 0.14f, stabilizer = 0.28f),
            allowedModes = setOf(DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 24, id = "oil_impasto", tool = BrushTool.OIL_IMPASTO,
            nameRo = "Ulei Bristle / Impasto", nameEn = "Oil Bristle / Impasto",
            category = BrushCategory.WET_TRADITIONAL_PAINT,
            renderEngine = BrushRenderEngine.BRISTLE_SMUDGE,
            popoverFamily = BrushPopoverFamily.OIL_BRISTLE,
            iconShape = ToolIconShape.OIL_BRUSH,
            defaultColorHex = "#FB7185FF", minThickness = 6f, maxThickness = 76f, defaultThickness = 24.0f,
            defaultParams = StrokeBrushParams("oil_impasto", opacity = 0.96f, pressureSensitivity = 0.78f, tiltSensitivity = 0.55f, grain = 0.55f, colorMix = 0.58f, taperStart = 0.15f, taperEnd = 0.25f, spacing = 0.13f, stabilizer = 0.25f),
            allowedModes = setOf(DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 25, id = "palette_knife", tool = BrushTool.PALETTE_KNIFE,
            nameRo = "Cuțit de Paletă", nameEn = "Palette Knife",
            category = BrushCategory.WET_TRADITIONAL_PAINT,
            renderEngine = BrushRenderEngine.BRISTLE_SMUDGE,
            popoverFamily = BrushPopoverFamily.OIL_BRISTLE,
            iconShape = ToolIconShape.PALETTE_KNIFE,
            defaultColorHex = "#FBBF24FF", minThickness = 10f, maxThickness = 80f, defaultThickness = 28.0f,
            defaultParams = StrokeBrushParams("palette_knife", opacity = 0.92f, pressureSensitivity = 0.62f, tiltSensitivity = 0.70f, colorMix = 0.72f, tipAngleDeg = 45f, spacing = 0.12f, stabilizer = 0.20f),
            allowedModes = setOf(DocumentMode.DRAWING),
        ),

        // === Cat. 6 — Aerograf & Lumină (26..28) ===
        ProBrushDefinition(
            number = 26, id = "soft_airbrush", tool = BrushTool.AIRBRUSH,
            nameRo = "Aerograf Moale", nameEn = "Soft Airbrush",
            category = BrushCategory.AIRBRUSH_LIGHT,
            renderEngine = BrushRenderEngine.GAUSSIAN_SOFT_STAMP,
            popoverFamily = BrushPopoverFamily.AIRBRUSH_GLOW,
            iconShape = ToolIconShape.AIRBRUSH_NOZZLE,
            defaultColorHex = "#F8FAFCFF", minThickness = 10f, maxThickness = 120f, defaultThickness = 46.0f,
            defaultParams = StrokeBrushParams("soft_airbrush", opacity = 0.55f, pressureSensitivity = 0.72f, softness = 0.92f, flow = 0.34f, spacing = 0.14f, stabilizer = 0.25f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 27, id = "hard_airbrush", tool = BrushTool.HARD_AIRBRUSH,
            nameRo = "Aerograf Ferm", nameEn = "Hard Airbrush",
            category = BrushCategory.AIRBRUSH_LIGHT,
            renderEngine = BrushRenderEngine.GAUSSIAN_SOFT_STAMP,
            popoverFamily = BrushPopoverFamily.AIRBRUSH_GLOW,
            iconShape = ToolIconShape.AIRBRUSH_NOZZLE,
            defaultColorHex = "#60A5FAFF", minThickness = 10f, maxThickness = 120f, defaultThickness = 32.0f,
            defaultParams = StrokeBrushParams("hard_airbrush", opacity = 0.78f, pressureSensitivity = 0.68f, softness = 0.45f, flow = 0.58f, spacing = 0.14f, stabilizer = 0.28f),
            allowedModes = setOf(DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 28, id = "neon_light_pen", tool = BrushTool.NEON_LIGHT_PEN,
            nameRo = "Neon / Lumină", nameEn = "Neon / Light Pen",
            category = BrushCategory.AIRBRUSH_LIGHT,
            renderEngine = BrushRenderEngine.GAUSSIAN_SOFT_STAMP,
            popoverFamily = BrushPopoverFamily.AIRBRUSH_GLOW,
            iconShape = ToolIconShape.NEON_WAND,
            defaultColorHex = "#A855F7FF", minThickness = 8f, maxThickness = 90f, defaultThickness = 22.0f,
            defaultParams = StrokeBrushParams("neon_light_pen", opacity = 0.95f, pressureSensitivity = 0.45f, softness = 0.85f, flow = 0.82f, spacing = 0.12f, stabilizer = 0.35f),
            blendMode = BlendModeType.SCREEN,
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),

        // === Cat. 7 — Tehnic, CAD & Hașură (29..31) ===
        ProBrushDefinition(
            number = 29, id = "construction_line", tool = BrushTool.CONSTRUCTION_LINE,
            nameRo = "Linie Construcție (CAD)", nameEn = "Construction Line Pen",
            category = BrushCategory.TECHNICAL_CAD_HATCHING,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.TECHNICAL_CAD,
            iconShape = ToolIconShape.TECHNICAL_RULER_PEN,
            defaultColorHex = "#38BDF8CC", minThickness = 0.5f, maxThickness = 12f, defaultThickness = 1.8f,
            defaultParams = StrokeBrushParams("construction_line", opacity = 0.72f, pressureSensitivity = 0.0f, lineStyle = LineStyleType.DASHED, stabilizer = 0.35f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 30, id = "dashed_technical_pen", tool = BrushTool.DASHED_PEN,
            nameRo = "Tehnic Întrerupt / Axă", nameEn = "Dashed / Centerline Technical Pen",
            category = BrushCategory.TECHNICAL_CAD_HATCHING,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.TECHNICAL_CAD,
            iconShape = ToolIconShape.TECHNICAL_RULER_PEN,
            defaultColorHex = "#F8FAFCFF", minThickness = 0.5f, maxThickness = 12f, defaultThickness = 2.6f,
            defaultParams = StrokeBrushParams("dashed_technical_pen", opacity = 1.0f, pressureSensitivity = 0.0f, lineStyle = LineStyleType.DASH_DOT, stabilizer = 0.35f),
            allowedModes = setOf(DocumentMode.NOTEBOOK, DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 31, id = "hatching_pen", tool = BrushTool.HATCHING_PEN,
            nameRo = "Hașură Paralelă / Cross", nameEn = "Parallel / Cross-Hatching Brush",
            category = BrushCategory.TECHNICAL_CAD_HATCHING,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.TECHNICAL_CAD,
            iconShape = ToolIconShape.TECHNICAL_RULER_PEN,
            defaultColorHex = "#CBD5E1FF", minThickness = 4f, maxThickness = 48f, defaultThickness = 18.0f,
            defaultParams = StrokeBrushParams("hatching_pen", opacity = 0.85f, pressureSensitivity = 0.25f, tipAngleDeg = 45f, spacing = 0.32f, lineStyle = LineStyleType.SOLID, stabilizer = 0.22f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),

        // === Cat. 8 — Texturi, Blend & Gumă (32..36) ===
        ProBrushDefinition(
            number = 32, id = "halftone_screentone", tool = BrushTool.HALFTONE_BRUSH,
            nameRo = "Halftone / Screentone", nameEn = "Halftone / Screentone Brush",
            category = BrushCategory.TEXTURES_BLEND_ERASER,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.SPRAY_TEXTURE,
            defaultColorHex = "#94A3B8FF", minThickness = 8f, maxThickness = 80f, defaultThickness = 28.0f,
            defaultParams = StrokeBrushParams("halftone_screentone", opacity = 0.78f, pressureSensitivity = 0.50f, grain = 0.75f, spacing = 0.24f, stabilizer = 0.20f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 33, id = "noise_grain_shading", tool = BrushTool.NOISE_SHADING_BRUSH,
            nameRo = "Umbre Granulate (Noise)", nameEn = "Noise / Grain Shading Brush",
            category = BrushCategory.TEXTURES_BLEND_ERASER,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.SPRAY_TEXTURE,
            defaultColorHex = "#8B5CF6FF", minThickness = 10f, maxThickness = 90f, defaultThickness = 32.0f,
            defaultParams = StrokeBrushParams("noise_grain_shading", opacity = 0.68f, pressureSensitivity = 0.65f, grain = 0.88f, scatter = 0.55f, spacing = 0.22f, stabilizer = 0.20f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 34, id = "stippling_splatter", tool = BrushTool.STIPPLING_SPLATTER,
            nameRo = "Stippling / Stropire", nameEn = "Stippling / Splatter Brush",
            category = BrushCategory.TEXTURES_BLEND_ERASER,
            renderEngine = BrushRenderEngine.PATTERN_STAMP,
            popoverFamily = BrushPopoverFamily.CHARCOAL_PASTEL,
            iconShape = ToolIconShape.SPRAY_TEXTURE,
            defaultColorHex = "#34D399FF", minThickness = 8f, maxThickness = 90f, defaultThickness = 26.0f,
            defaultParams = StrokeBrushParams("stippling_splatter", opacity = 0.86f, pressureSensitivity = 0.60f, grain = 0.80f, scatter = 0.85f, spacing = 0.30f, stabilizer = 0.15f),
            allowedModes = setOf(DocumentMode.SKETCH, DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 35, id = "smudge_blender", tool = BrushTool.SMUDGE_BLEND,
            nameRo = "Smudge / Blender", nameEn = "Smudge / Blender",
            category = BrushCategory.TEXTURES_BLEND_ERASER,
            renderEngine = BrushRenderEngine.BRISTLE_SMUDGE,
            popoverFamily = BrushPopoverFamily.SMUDGE_BLENDER,
            iconShape = ToolIconShape.SMUDGE_FINGER,
            defaultColorHex = "#94A3B8FF", minThickness = 6f, maxThickness = 80f, defaultThickness = 24.0f,
            defaultParams = StrokeBrushParams("smudge_blender", opacity = 0.72f, pressureSensitivity = 0.75f, softness = 0.65f, colorMix = 0.85f, spacing = 0.12f, stabilizer = 0.20f),
            allowedModes = setOf(DocumentMode.DRAWING),
        ),
        ProBrushDefinition(
            number = 36, id = "eraser_pro", tool = BrushTool.ERASER_STROKE,
            nameRo = "Gumă (Stroke / Precizie / Plastică)", nameEn = "Erasers (Whole / Precision / Kneaded)",
            category = BrushCategory.TEXTURES_BLEND_ERASER,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.ERASER,
            iconShape = ToolIconShape.ERASER_BLOCK,
            defaultColorHex = "#F472B6FF", minThickness = 4f, maxThickness = 80f, defaultThickness = 22.0f,
            defaultParams = StrokeBrushParams("eraser_pro", opacity = 1.0f, pressureSensitivity = 0.40f, stabilizer = 0.0f),
        ),
    )

    private val byTool: Map<BrushTool, ProBrushDefinition> = buildMap {
        for (def in ALL_36_BRUSHES) {
            put(def.tool, def)
        }
        // Map auxiliary tools cleanly to exact definitions
        val technicalDef = ProBrushDefinition(
            number = 18, id = "technical_pen", tool = BrushTool.TECHNICAL_PEN,
            nameRo = "Stilou Tehnic (CAD)", nameEn = "Technical Pen",
            category = BrushCategory.TECHNICAL_CAD_HATCHING,
            renderEngine = BrushRenderEngine.VECTOR_RIBBON,
            popoverFamily = BrushPopoverFamily.TECHNICAL_CAD,
            iconShape = ToolIconShape.TECHNICAL_RULER_PEN,
            defaultColorHex = "#F8FAFCFF", minThickness = 0.5f, maxThickness = 12f, defaultThickness = 2.6f,
            defaultParams = StrokeBrushParams("technical_pen", opacity = 1.0f, pressureSensitivity = 0.0f, lineStyle = LineStyleType.SOLID, stabilizer = 0.30f),
        )
        put(BrushTool.TECHNICAL_PEN, technicalDef)
        put(
            BrushTool.ERASER_PARTIAL,
            getValue(BrushTool.ERASER_STROKE).copy(
                id = "eraser_partial", tool = BrushTool.ERASER_PARTIAL, nameRo = "Gumă Precizie",
            ),
        )
        put(
            BrushTool.KNEADED_ERASER,
            getValue(BrushTool.ERASER_STROKE).copy(
                id = "kneaded_eraser", tool = BrushTool.KNEADED_ERASER, nameRo = "Gumă Plastică",
                defaultParams = StrokeBrushParams("kneaded_eraser", opacity = 0.55f, pressureSensitivity = 0.85f),
            ),
        )
        put(
            BrushTool.CALLOUT_ARROW,
            technicalDef.copy(
                id = "callout_arrow", tool = BrushTool.CALLOUT_ARROW, nameRo = "Săgeată Callout",
                defaultColorHex = "#FBBF24FF", defaultThickness = 3.0f,
            ),
        )
        put(
            BrushTool.DIMENSION_TOOL,
            technicalDef.copy(
                id = "dimension_tool", tool = BrushTool.DIMENSION_TOOL, nameRo = "Cote Live",
                iconShape = ToolIconShape.DIMENSION_CALIPER,
                defaultColorHex = "#38BDF8FF", defaultThickness = 2.0f,
            ),
        )
    }

    fun definitionFor(tool: BrushTool): ProBrushDefinition =
        byTool[tool] ?: ALL_36_BRUSHES.first()

    fun iconShapeFor(tool: BrushTool): ToolIconShape = when (tool) {
        BrushTool.SEMANTIC_LASSO, BrushTool.MARQUEE_RECT, BrushTool.MAGIC_WAND -> ToolIconShape.LASSO_LOOP
        BrushTool.SMART_TAPE -> ToolIconShape.SMART_TAPE_ROLL
        BrushTool.FLOOD_FILL, BrushTool.GRADIENT_TOOL -> ToolIconShape.FLOOD_BUCKET
        BrushTool.BEZIER_PEN -> ToolIconShape.BEZIER_NIB
        BrushTool.HAND_PAN -> ToolIconShape.HAND_TOOL
        BrushTool.DIMENSION_TOOL -> ToolIconShape.DIMENSION_CALIPER
        BrushTool.LIQUIFY_TOOL -> ToolIconShape.SMUDGE_FINGER
        else -> byTool[tool]?.iconShape ?: ToolIconShape.BALLPOINT
    }

    fun defaultToolConfig(tool: BrushTool): ToolConfig {
        val def = byTool[tool]
        return if (def != null) {
            ToolConfig(
                tool = tool,
                colorHex = def.defaultColorHex,
                thickness = def.defaultThickness,
                params = def.defaultParams,
                blendMode = def.blendMode,
            )
        } else {
            val preset = BrushEngine.defaultPreset(tool)
            ToolConfig(
                tool = tool,
                colorHex = "#8B5CF6FF",
                thickness = preset.baseWidth,
                params = StrokeBrushParams(
                    brushId = tool.name.lowercase(),
                    opacity = preset.opacity,
                    stabilizer = preset.stabilizerStrength,
                ),
                blendMode = preset.blendMode,
            )
        }
    }

    fun defaultToolConfigMap(): Map<BrushTool, ToolConfig> =
        BrushTool.entries.associateWith { defaultToolConfig(it) }

    fun toLegacyBrushPreset(cfg: ToolConfig): BrushPreset {
        val base = BrushEngine.defaultPreset(cfg.tool)
        return base.copy(
            tool = cfg.tool,
            baseWidth = cfg.thickness,
            opacity = cfg.params.opacity,
            stabilizerStrength = cfg.params.stabilizer,
            tiltShadingFactor = cfg.params.tiltSensitivity,
            blendMode = cfg.blendMode,
            textureGrain = cfg.params.grain,
        )
    }

    /**
     * Generates a smooth, deterministic S-curve stroke simulating realistic Focus Pen Pro
     * pressure (0.15 -> 1.0 -> 0.25) and tilt for Live Popover & Brush Library previews.
     */
    fun generatePreviewSCurvePoints(
        width: Float,
        height: Float,
        sampleCount: Int = 56,
        tiltRadians: Float = 0.52f,
    ): List<StrokePoint> {
        val padX = width * 0.12f
        val spanX = (width - padX * 2f).coerceAtLeast(10f)
        val midY = height * 0.5f
        val ampY = height * 0.27f
        val pts = ArrayList<StrokePoint>(sampleCount)
        for (i in 0 until sampleCount) {
            val t = i.toFloat() / (sampleCount - 1).coerceAtLeast(1)
            val x = padX + spanX * t
            val y = midY - sin(t * 2f * PI.toFloat()) * ampY
            // Pressure curve: 0.15 -> 1.0 (center) -> 0.25 (tail)
            val pressure = if (t <= 0.5f) {
                0.15f + 0.85f * sin(t * PI.toFloat())
            } else {
                0.25f + 0.75f * sin(t * PI.toFloat())
            }.coerceIn(0.15f, 1.0f)
            val rot = (t - 0.5f) * 0.85f
            pts += StrokePoint(
                x = x,
                y = y,
                p = pressure,
                tilt = tiltRadians,
                rot = rot,
                dt = i * 8L,
            )
        }
        return pts
    }

    /**
     * Computes true variable-width ribbon left/right vertices from pressure, velocity, start/end taper,
     * and Barrel Roll nib orientation for crisp calligraphic / fountain / G-Pen / marker rendering.
     */
    fun buildVariableWidthRibbon(
        points: List<StrokePoint>,
        baseWidth: Float,
        params: StrokeBrushParams,
        tool: BrushTool,
    ): List<RibbonEdgePoint> {
        if (points.size < 2) return emptyList()
        val n = points.size
        val out = ArrayList<RibbonEdgePoint>(n)
        val sens = params.pressureSensitivity.coerceIn(0f, 1f)
        val fixedAngleRad = Math.toRadians(params.tipAngleDeg.toDouble()).toFloat()
        val isChisel = tool == BrushTool.HIGHLIGHTER ||
            tool == BrushTool.ALCOHOL_MARKER ||
            tool == BrushTool.FLAT_ITALIC_NIB ||
            tool == BrushTool.POSCA_PAINT_MARKER

        for (i in 0 until n) {
            val p = points[i]
            val prev = points[(i - 1).coerceAtLeast(0)]
            val next = points[(i + 1).coerceAtMost(n - 1)]
            val tx = next.x - prev.x
            val ty = next.y - prev.y
            val len = hypot(tx, ty).coerceAtLeast(0.001f)
            val nx = -ty / len
            val ny = tx / len

            val progress = i.toFloat() / (n - 1).coerceAtLeast(1)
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

            // Velocity modulation (faster stroke -> slightly finer calligraphic hairlines)
            val dtMs = (p.dt - prev.dt).coerceAtLeast(1L).toFloat()
            val speed = hypot(p.x - prev.x, p.y - prev.y) / dtMs
            val speedMod = (1.0f - (speed * 0.045f).coerceIn(0f, 0.28f) * sens)

            val pVal = p.p.coerceIn(0.05f, 1f)
            val pressureFactor = when (tool) {
                BrushTool.INKING_GPEN, BrushTool.BRUSH_LETTERING ->
                    (1f - sens) + sens * (0.12f + 1.48f * pVal * pVal)
                BrushTool.FOUNTAIN_PEN, BrushTool.CALLIGRAPHY_PEN, BrushTool.FLAT_ITALIC_NIB -> {
                    val nibAngle = if (abs(p.rot) > 0.01f) p.rot else fixedAngleRad
                    val strokeAngle = kotlin.math.atan2(ty.toDouble(), tx.toDouble()).toFloat()
                    val crossFactor = 0.28f + 0.72f * abs(sin(strokeAngle - nibAngle))
                    val tipScale = (0.65f + (params.tipSize / 12f).coerceIn(0f, 0.85f))
                    ((1f - sens) + sens * (0.25f + 1.15f * pVal)) * crossFactor * tipScale
                }
                BrushTool.HIGHLIGHTER, BrushTool.ALCOHOL_MARKER, BrushTool.POSCA_PAINT_MARKER -> {
                    val nibAngle = if (abs(p.rot) > 0.01f) p.rot else fixedAngleRad
                    val strokeAngle = kotlin.math.atan2(ty.toDouble(), tx.toDouble()).toFloat()
                    0.55f + 0.45f * abs(sin(strokeAngle - nibAngle))
                }
                else -> (1f - sens) + sens * (0.55f + 0.65f * pVal)
            }

            val halfW = (baseWidth * 0.5f * pressureFactor * startTaper * endTaper * speedMod).coerceAtLeast(0.45f)

            // For chisel tips, orient the edge vector along the chisel angle
            val (ox, oy) = if (isChisel && tool != BrushTool.POSCA_PAINT_MARKER) {
                val nibAngle = if (abs(p.rot) > 0.01f) p.rot else fixedAngleRad
                cos(nibAngle) * halfW to sin(nibAngle) * halfW
            } else {
                nx * halfW to ny * halfW
            }

            out += RibbonEdgePoint(
                leftX = p.x + ox,
                leftY = p.y + oy,
                rightX = p.x - ox,
                rightY = p.y - oy,
                halfWidth = halfW,
            )
        }
        return out
    }
}
