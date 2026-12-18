package com.smartnotes.engine.profile

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.SketchSubMode

data class ToolDescriptor(
    val tool: BrushTool,
    val labelRo: String,
    val labelEn: String,
    val icon: String,
)

enum class WorkspaceCapability {
    NOTEBOOK_PAGES,
    MARGIN_EXPANSION,
    SMART_TAPE,
    AUDIO_SYNC,
    MATH_FX,
    PDF_ANNOTATE,
    TEXT_INPUT,
    SIMPLE_LAYERS,
    FULL_LAYERS_PRO,
    RULER_PROTRACTOR,
    COMPASS_ARC,
    ENGINEERING_DIMENSIONS,
    SNAP_GRID_ISOMETRIC,
    SYMMETRY_GUIDE,
    FLOOD_FILL,
    GRADIENT_TOOL,
    TRANSFORM_WARP,
    COLOR_PICKER_PRO,
    DYNAMIC_GRIDS,
}

data class RadialSlot(
    val labelRo: String,
    val labelEn: String,
    val tool: BrushTool? = null,
    val actionId: String? = null, // "colors", "undo", "layers", "math", "ruler"
)

/**
 * Single Source of Truth mapping each DocumentMode (+ SketchSubMode) strictly to its allowed
 * brushes, tools, panel capabilities, and Focus Pen Pro Radial Menu slots.
 */
data class WorkspaceToolProfile(
    val mode: DocumentMode,
    val sketchSubMode: SketchSubMode? = null,
    val badgeRo: String,
    val badgeEn: String,
    val tools: List<ToolDescriptor>,
    val capabilities: Set<WorkspaceCapability>,
    val radialSlots: List<RadialSlot>,
    val defaultTool: BrushTool,
) {
    fun supportsTool(tool: BrushTool): Boolean =
        tools.any { it.tool == tool } ||
            (tool == BrushTool.ERASER_PARTIAL && tools.any { it.tool == BrushTool.ERASER_STROKE || it.tool == BrushTool.KNEADED_ERASER })

    fun hasCapability(cap: WorkspaceCapability): Boolean = cap in capabilities

    fun coerceTool(current: BrushTool): BrushTool =
        if (supportsTool(current)) current else defaultTool

    companion object {
        fun forMode(
            mode: DocumentMode,
            sketchSubMode: SketchSubMode = SketchSubMode.ARTSY,
        ): WorkspaceToolProfile = when (mode) {
            DocumentMode.NOTEBOOK -> WorkspaceToolProfile(
                mode = DocumentMode.NOTEBOOK,
                badgeRo = "Caiet",
                badgeEn = "Notebook",
                defaultTool = BrushTool.FOUNTAIN_PEN,
                tools = listOf(
                    ToolDescriptor(BrushTool.HAND_PAN, "Mută", "Pan", "✋"),
                    ToolDescriptor(BrushTool.FOUNTAIN_PEN, "Stilou", "Fountain", "✒"),
                    ToolDescriptor(BrushTool.BALLPOINT_PEN, "Pix", "Ballpoint", "🖊"),
                    ToolDescriptor(BrushTool.TECHNICAL_PEN, "Monoline", "Monoline", "📏"),
                    ToolDescriptor(BrushTool.HIGHLIGHTER, "Marker", "Highlighter", "🖍"),
                    ToolDescriptor(BrushTool.ERASER_STROKE, "Gumă", "Eraser", "⌫"),
                    ToolDescriptor(BrushTool.TEXT_TOOL, "Text", "Text", "T"),
                    ToolDescriptor(BrushTool.SEMANTIC_LASSO, "Lasso", "Lasso", "◯"),
                    ToolDescriptor(BrushTool.SMART_TAPE, "Bandă", "Tape", "▭"),
                ),
                capabilities = setOf(
                    WorkspaceCapability.NOTEBOOK_PAGES,
                    WorkspaceCapability.MARGIN_EXPANSION,
                    WorkspaceCapability.SMART_TAPE,
                    WorkspaceCapability.AUDIO_SYNC,
                    WorkspaceCapability.MATH_FX,
                    WorkspaceCapability.PDF_ANNOTATE,
                    WorkspaceCapability.TEXT_INPUT,
                ),
                radialSlots = listOf(
                    RadialSlot("Stilou", "Fountain", tool = BrushTool.FOUNTAIN_PEN),
                    RadialSlot("Marker", "Highlight", tool = BrushTool.HIGHLIGHTER),
                    RadialSlot("Gumă", "Eraser", tool = BrushTool.ERASER_STROKE),
                    RadialSlot("Bandă", "Tape", tool = BrushTool.SMART_TAPE),
                    RadialSlot("Math fx", "Math fx", actionId = "math"),
                    RadialSlot("Undo", "Undo", actionId = "undo"),
                ),
            )

            DocumentMode.SKETCH -> when (sketchSubMode) {
                SketchSubMode.ARTSY -> WorkspaceToolProfile(
                    mode = DocumentMode.SKETCH,
                    sketchSubMode = SketchSubMode.ARTSY,
                    badgeRo = "Schiță • Artsy",
                    badgeEn = "Sketch • Artsy",
                    defaultTool = BrushTool.GRAPHITE_PENCIL,
                    tools = listOf(
                        ToolDescriptor(BrushTool.HAND_PAN, "Mută", "Pan", "✋"),
                        ToolDescriptor(BrushTool.GRAPHITE_PENCIL, "Grafit", "Graphite", "✏"),
                        ToolDescriptor(BrushTool.CHARCOAL_PENCIL, "Cărbune", "Charcoal", "◼"),
                        ToolDescriptor(BrushTool.MECHANICAL_PENCIL, "Mecanic", "Mech.", "✎"),
                        ToolDescriptor(BrushTool.FINELINER, "Fineliner", "Fineliner", "✒"),
                        ToolDescriptor(BrushTool.ALCOHOL_MARKER, "Marker", "Alcohol", "🖍"),
                        ToolDescriptor(BrushTool.HATCHING_PEN, "Hașură", "Hatching", "▤"),
                        ToolDescriptor(BrushTool.KNEADED_ERASER, "Gumă Pl.", "Kneaded", "⌫"),
                        ToolDescriptor(BrushTool.SEMANTIC_LASSO, "Lasso", "Lasso", "◯"),
                    ),
                    capabilities = setOf(
                        WorkspaceCapability.SIMPLE_LAYERS,
                        WorkspaceCapability.DYNAMIC_GRIDS,
                        WorkspaceCapability.RULER_PROTRACTOR,
                    ),
                    radialSlots = listOf(
                        RadialSlot("Grafit", "Graphite", tool = BrushTool.GRAPHITE_PENCIL),
                        RadialSlot("Cărbune", "Charcoal", tool = BrushTool.CHARCOAL_PENCIL),
                        RadialSlot("Fineliner", "Fineliner", tool = BrushTool.FINELINER),
                        RadialSlot("Gumă", "Kneaded", tool = BrushTool.KNEADED_ERASER),
                        RadialSlot("Culori", "Colors", actionId = "colors"),
                        RadialSlot("Undo", "Undo", actionId = "undo"),
                    ),
                )

                SketchSubMode.ENGINEERING -> WorkspaceToolProfile(
                    mode = DocumentMode.SKETCH,
                    sketchSubMode = SketchSubMode.ENGINEERING,
                    badgeRo = "Schiță • Engineering",
                    badgeEn = "Sketch • Engineering",
                    defaultTool = BrushTool.TECHNICAL_PEN,
                    tools = listOf(
                        ToolDescriptor(BrushTool.HAND_PAN, "Mută", "Pan", "✋"),
                        ToolDescriptor(BrushTool.TECHNICAL_PEN, "Tehnic", "Technical", "✒"),
                        ToolDescriptor(BrushTool.CONSTRUCTION_LINE, "Constr.", "Constr.", "┄"),
                        ToolDescriptor(BrushTool.CALLOUT_ARROW, "Săgeată", "Callout", "↗"),
                        ToolDescriptor(BrushTool.ERASER_STROKE, "Gumă", "Eraser", "⌫"),
                        ToolDescriptor(BrushTool.SEMANTIC_LASSO, "Lasso", "Lasso", "◯"),
                    ),
                    capabilities = setOf(
                        WorkspaceCapability.SIMPLE_LAYERS,
                        WorkspaceCapability.RULER_PROTRACTOR,
                        WorkspaceCapability.COMPASS_ARC,
                        WorkspaceCapability.ENGINEERING_DIMENSIONS,
                        WorkspaceCapability.SNAP_GRID_ISOMETRIC,
                        WorkspaceCapability.DYNAMIC_GRIDS,
                        WorkspaceCapability.MATH_FX,
                    ),
                    radialSlots = listOf(
                        RadialSlot("Tehnic", "Technical", tool = BrushTool.TECHNICAL_PEN),
                        RadialSlot("Constr.", "Constr.", tool = BrushTool.CONSTRUCTION_LINE),
                        RadialSlot("Săgeată", "Arrow", tool = BrushTool.CALLOUT_ARROW),
                        RadialSlot("Riglă", "Ruler", actionId = "ruler"),
                        RadialSlot("Math fx", "Math fx", actionId = "math"),
                        RadialSlot("Undo", "Undo", actionId = "undo"),
                    ),
                )
            }

            DocumentMode.DRAWING -> WorkspaceToolProfile(
                mode = DocumentMode.DRAWING,
                badgeRo = "Desen",
                badgeEn = "Drawing",
                defaultTool = BrushTool.INKING_GPEN,
                tools = listOf(
                    ToolDescriptor(BrushTool.HAND_PAN, "Mută", "Pan", "✋"),
                    ToolDescriptor(BrushTool.WATERCOLOR_BRUSH, "Acuarelă", "Watercolor", "💧"),
                    ToolDescriptor(BrushTool.OIL_IMPASTO, "Ulei", "Oil/Impasto", "🖌"),
                    ToolDescriptor(BrushTool.AIRBRUSH, "Aerograf", "Airbrush", "☁"),
                    ToolDescriptor(BrushTool.INKING_GPEN, "G-Pen", "G-Pen", "✒"),
                    ToolDescriptor(BrushTool.PASTEL_BRUSH, "Pastel", "Pastel", "▒"),
                    ToolDescriptor(BrushTool.SMUDGE_BLEND, "Smudge", "Smudge", "👆"),
                    ToolDescriptor(BrushTool.FLOOD_FILL, "Fill", "ColorDrop", "🪣"),
                    ToolDescriptor(BrushTool.BEZIER_PEN, "Bézier", "Bézier", "⌒"),
                    ToolDescriptor(BrushTool.ERASER_STROKE, "Gumă", "Eraser", "⌫"),
                    ToolDescriptor(BrushTool.SEMANTIC_LASSO, "Selecție", "Select", "◯"),
                ),
                capabilities = setOf(
                    WorkspaceCapability.FULL_LAYERS_PRO,
                    WorkspaceCapability.FLOOD_FILL,
                    WorkspaceCapability.SYMMETRY_GUIDE,
                    WorkspaceCapability.GRADIENT_TOOL,
                    WorkspaceCapability.TRANSFORM_WARP,
                    WorkspaceCapability.COLOR_PICKER_PRO,
                    WorkspaceCapability.DYNAMIC_GRIDS,
                ),
                radialSlots = listOf(
                    RadialSlot("G-Pen", "G-Pen", tool = BrushTool.INKING_GPEN),
                    RadialSlot("Acuarelă", "Water", tool = BrushTool.WATERCOLOR_BRUSH),
                    RadialSlot("Smudge", "Smudge", tool = BrushTool.SMUDGE_BLEND),
                    RadialSlot("Gumă", "Eraser", tool = BrushTool.ERASER_STROKE),
                    RadialSlot("Layere", "Layers", actionId = "layers"),
                    RadialSlot("Culori", "Colors", actionId = "colors"),
                ),
            )
        }
    }
}
