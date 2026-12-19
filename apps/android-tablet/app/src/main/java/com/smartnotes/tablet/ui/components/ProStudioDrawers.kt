package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.smartnotes.engine.brush.ArtBrushCategory
import com.smartnotes.engine.brush.ArtBrushPreset
import com.smartnotes.engine.brush.BrushCategory
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.grid.DynamicGridType
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.PressureCurve
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.profile.WorkspaceCapability
import com.smartnotes.engine.profile.WorkspaceToolProfile
import com.smartnotes.engine.tools.LiquifyMode
import com.smartnotes.engine.tools.MeasurementUnit
import com.smartnotes.engine.tools.PrecisionGuidesState
import com.smartnotes.engine.tools.RulerState
import com.smartnotes.engine.tools.SymmetryConfig
import com.smartnotes.engine.tools.SymmetryMode
import com.smartnotes.tablet.ink.LiveBrushPreviewView
import com.smartnotes.tablet.ui.theme.ElectricViolet

/**
 * LEVEL 2 — Grouped Drawer 1: 36-Brush Library (8 Categories + Search + Live S-Curve Preview)
 * & Optional Pro Brush Studio (Stabilizer, Pressure Curve, Taper Start/End, Spacing, Scatter, Barrel Roll, Color Mix).
 */
@Composable
fun BrushLibraryStudioDrawer(
    initialStudioTab: Boolean,
    mode: DocumentMode,
    activeConfig: ToolConfig,
    activePressureCurve: PressureCurve,
    replacingSlotIndex: Int?,
    artBrushPresets: List<ArtBrushPreset> = emptyList(),
    activeArtBrushId: String? = null,
    brushImportStatus: String? = null,
    onSelectBrushFromLibrary: (BrushTool) -> Unit,
    onSelectArtBrushPreset: (ArtBrushPreset) -> Unit = {},
    onLaunchBrushImportPicker: () -> Unit = {},
    onUpdateConfig: (ToolConfig) -> Unit,
    onUpdatePressureCurve: (PressureCurve) -> Unit,
    onSaveFavoritePreset: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 0 = Built-in 36 Studio Brushes, 1 = Open-Source CC0 Art Packs + Imported, 2 = Brush Studio
    var activeTab by remember(initialStudioTab) { mutableStateOf(if (initialStudioTab) 2 else 0) }
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<BrushCategory?>(null) }
    var selectedArtCategory by remember { mutableStateOf<ArtBrushCategory?>(null) }
    var presetName by remember { mutableStateOf("") }

    val filteredBrushes = remember(search, selectedCategory, mode) {
        ProBrushEngine.ALL_36_BRUSHES.filter { def ->
            val modeOk = mode != DocumentMode.NOTEBOOK || DocumentMode.NOTEBOOK in def.allowedModes
            val catOk = selectedCategory == null || def.category == selectedCategory
            val q = search.trim().lowercase()
            val qOk = q.isEmpty() || def.nameRo.lowercase().contains(q) ||
                def.nameEn.lowercase().contains(q) ||
                def.renderEngine.labelRo.lowercase().contains(q)
            modeOk && catOk && qOk
        }
    }

    val filteredArtBrushes = remember(search, selectedArtCategory, artBrushPresets) {
        val q = search.trim().lowercase()
        artBrushPresets.filter { preset ->
            val catOk = selectedArtCategory == null || preset.category == selectedArtCategory
            val qOk = q.isEmpty() || preset.name.lowercase().contains(q) ||
                preset.packName.lowercase().contains(q) ||
                preset.author.lowercase().contains(q)
            catOk && qOk
        }
    }

    Surface(
        modifier = modifier
            .width(390.dp)
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF5161820),
        shadowElevation = 16.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                ) {
                    FilterChip(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        label = {
                            Text(
                                if (replacingSlotIndex != null) "📚 Slot #${replacingSlotIndex + 1}" else "📚 Core (36)",
                                fontSize = 10.sp,
                            )
                        },
                    )
                    if (mode != DocumentMode.NOTEBOOK) {
                        FilterChip(
                            selected = activeTab == 1,
                            onClick = { activeTab = 1 },
                            label = { Text("🎨 Art CC0 (${artBrushPresets.size})", fontSize = 10.sp) },
                        )
                    }
                    FilterChip(
                        selected = activeTab == 2,
                        onClick = { activeTab = 2 },
                        label = { Text("⚙ Studio", fontSize = 10.sp) },
                    )
                }
                TextButton(onClick = onClose) { Text("×", color = Color(0xFF94A3B8), fontSize = 16.sp) }
            }

            if (activeTab == 0) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Caută din cele 36 brush-uri...", fontSize = 12.sp) },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("Toate", fontSize = 10.sp) },
                    )
                    BrushCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.titleRo, fontSize = 10.sp) },
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.height(350.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filteredBrushes, key = { it.id }) { def ->
                        val selected = activeConfig.tool == def.tool && activeArtBrushId == null
                        val itemPreviewCfg = remember(def.id) { ProBrushEngine.defaultToolConfig(def.tool) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) ElectricViolet.copy(alpha = 0.22f) else Color(0xFF1D202A))
                                .border(1.dp, if (selected) ElectricViolet else Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                .clickable { onSelectBrushFromLibrary(def.tool) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${def.number}. ${def.nameRo}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = def.renderEngine.labelRo,
                                    color = ElectricViolet,
                                    fontSize = 9.sp,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            ) {
                                AndroidView(
                                    modifier = Modifier.matchParentSize(),
                                    factory = { ctx -> LiveBrushPreviewView(ctx).apply { previewConfig = itemPreviewCfg } },
                                    update = { view -> view.previewConfig = itemPreviewCfg },
                                )
                            }
                        }
                    }
                }
            } else if (activeTab == 1) {
                // REAL OPEN-SOURCE ART BRUSH PACKS (MyPaint CC0 + Krita/David Revoy CC0 + Importer .myb/.gbr/.abr/.zip)
                Button(
                    onClick = onLaunchBrushImportPicker,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                ) {
                    Text("+ Importă Brush / Pack (.myb, .gbr, .abr, .zip)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }

                brushImportStatus?.let { status ->
                    Text(
                        text = status,
                        color = if (status.startsWith("Eroare")) Color(0xFFF87171) else Color(0xFF34D399),
                        fontSize = 10.sp,
                    )
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Caută MyPaint / Krita / Importate...", fontSize = 12.sp) },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FilterChip(
                        selected = selectedArtCategory == null,
                        onClick = { selectedArtCategory = null },
                        label = { Text("Toate (${artBrushPresets.size})", fontSize = 10.sp) },
                    )
                    val importedCount = artBrushPresets.count { it.isImported }
                    FilterChip(
                        selected = selectedArtCategory == ArtBrushCategory.IMPORTED,
                        onClick = { selectedArtCategory = ArtBrushCategory.IMPORTED },
                        label = { Text("Importate ($importedCount)", fontSize = 10.sp) },
                    )
                    ArtBrushCategory.entries.filter { it != ArtBrushCategory.IMPORTED }.forEach { cat ->
                        FilterChip(
                            selected = selectedArtCategory == cat,
                            onClick = { selectedArtCategory = cat },
                            label = { Text(cat.titleRo, fontSize = 10.sp) },
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (filteredArtBrushes.isEmpty()) {
                        item {
                            Text(
                                text = if (selectedArtCategory == ArtBrushCategory.IMPORTED) {
                                    "Nu ai importat încă niciun brush. Apasă '+ Importă Brush / Pack' pentru .myb, .gbr, .abr sau .zip."
                                } else {
                                    "Niciun brush găsit pentru filtrul curent."
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        items(filteredArtBrushes, key = { it.id }) { preset ->
                            val selected = activeArtBrushId == preset.id
                            val itemPreviewCfg = remember(preset.id) { preset.toToolConfig("#F8FAFCFF") }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) ElectricViolet.copy(alpha = 0.24f) else Color(0xFF1D202A))
                                    .border(1.dp, if (selected) ElectricViolet else Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                    .clickable { onSelectArtBrushPreset(preset) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = preset.name,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "${preset.packName} • ${preset.grainKind}",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 9.sp,
                                        )
                                    }
                                    Text(
                                        text = if (preset.isImported) "IMPORTAT" else preset.license,
                                        color = if (preset.isImported) Color(0xFF34D399) else Color(0xFF38BDF8),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                ) {
                                    AndroidView(
                                        modifier = Modifier.matchParentSize(),
                                        factory = { ctx -> LiveBrushPreviewView(ctx).apply { previewConfig = itemPreviewCfg } },
                                        update = { view -> view.previewConfig = itemPreviewCfg },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Advanced Brush Studio Tab
                val p = activeConfig.params
                Column(
                    modifier = Modifier
                        .height(380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    ) {
                        AndroidView(
                            modifier = Modifier.matchParentSize(),
                            factory = { ctx -> LiveBrushPreviewView(ctx).apply { previewConfig = activeConfig } },
                            update = { view -> view.previewConfig = activeConfig },
                        )
                    }

                    Text("Curbă Presiune (16.384 niveluri)", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            PressureCurve.LINEAR to "Liniară",
                            PressureCurve.LOGARITHMIC to "Soft (Log)",
                            PressureCurve.EXPONENTIAL to "Ferm (Exp)",
                        ).forEach { (curve, lbl) ->
                            FilterChip(
                                selected = activePressureCurve == curve,
                                onClick = { onUpdatePressureCurve(curve) },
                                label = { Text(lbl, fontSize = 10.sp) },
                            )
                        }
                    }

                    StudioSliderRow("Stabilizer / StreamLine", "${(p.stabilizer * 100).toInt()}%", p.stabilizer, 0f..0.90f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(stabilizer = it)))
                    }
                    StudioSliderRow("Taper Start", "${(p.taperStart * 100).toInt()}%", p.taperStart, 0f..0.95f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(taperStart = it)))
                    }
                    StudioSliderRow("Taper End", "${(p.taperEnd * 100).toInt()}%", p.taperEnd, 0f..0.95f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(taperEnd = it)))
                    }
                    StudioSliderRow("Spacing", "${(p.spacing * 100).toInt()}%", p.spacing, 0.10f..0.60f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(spacing = it)))
                    }
                    StudioSliderRow("Scatter", "${(p.scatter * 100).toInt()}%", p.scatter, 0f..1f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(scatter = it)))
                    }
                    StudioSliderRow("Barrel Roll / Tip Angle", "${p.tipAngleDeg.toInt()}°", p.tipAngleDeg, 0f..90f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(tipAngleDeg = it)))
                    }
                    StudioSliderRow("Color Mix / Wet Load", "${(p.colorMix * 100).toInt()}%", p.colorMix, 0f..1f) {
                        onUpdateConfig(activeConfig.copy(params = p.copy(colorMix = it)))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("Nume preset nou...", fontSize = 11.sp) },
                        )
                        Button(
                            onClick = {
                                val lbl = presetName.trim().ifEmpty { "${ProBrushEngine.definitionFor(activeConfig.tool).nameRo} ${activeConfig.thickness.toInt()}" }
                                onSaveFavoritePreset(lbl)
                                presetName = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        ) { Text("Salvează", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioSliderRow(
    label: String,
    valStr: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color(0xFFCBD5E1), fontSize = 11.sp)
            Text(valStr, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, modifier = Modifier.height(26.dp))
    }
}

/**
 * LEVEL 2 — Grouped Drawer 2: Precision & Guides Popover
 * Combines Magnetic Ruler, Protractor, Compass/Arc, French Curve, CAD-Lite Snaps,
 * GPU LOD Grids, Symmetry Guides, ColorDrop Flood Fill, Liquify, Bézier & Reference Window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrecisionGuidesPopover(
    mode: DocumentMode,
    profile: WorkspaceToolProfile,
    ruler: RulerState,
    grid: GridConfig,
    symmetry: SymmetryConfig,
    guides: PrecisionGuidesState,
    onToggleRuler: () -> Unit,
    onUpdateGrid: (GridConfig) -> Unit,
    onUpdateSymmetry: (SymmetryConfig) -> Unit,
    onUpdateGuides: (PrecisionGuidesState) -> Unit,
    onSelectProTool: (BrushTool) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(340.dp)
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF5161820),
        shadowElevation = 16.dp,
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .height(430.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("📐 Precizie, Ghidaje & Pro Tools", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onClose) { Text("×", color = Color(0xFF94A3B8), fontSize = 16.sp) }
            }

            // Physical Guides (Ruler, Protractor, Compass, French Curve)
            Text("Instrumente de Precizie", color = Color(0xFF94A3B8), fontSize = 11.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = ruler.visible, onClick = onToggleRuler, label = { Text("📏 Riglă Magnetică", fontSize = 10.sp) })
                FilterChip(
                    selected = guides.protractorVisible,
                    onClick = { onUpdateGuides(guides.copy(protractorVisible = !guides.protractorVisible)) },
                    label = { Text("◔ Raportor", fontSize = 10.sp) },
                )
                FilterChip(
                    selected = guides.compassVisible,
                    onClick = { onUpdateGuides(guides.copy(compassVisible = !guides.compassVisible)) },
                    label = { Text("◯ Compas / Arc", fontSize = 10.sp) },
                )
                FilterChip(
                    selected = guides.frenchCurveVisible,
                    onClick = { onUpdateGuides(guides.copy(frenchCurveVisible = !guides.frenchCurveVisible)) },
                    label = { Text("∿ Curbă Franceză", fontSize = 10.sp) },
                )
            }
            if (guides.compassVisible) {
                StudioSliderRow("Rază Compas (R)", "${guides.compassRadiusWorld.toInt()} px", guides.compassRadiusWorld, 30f..420f) {
                    onUpdateGuides(guides.copy(compassRadiusWorld = it))
                }
            }

            // CAD-Lite Snaps & Measurement Units (Sketch Engineering / Sketch / Drawing)
            if (mode == DocumentMode.SKETCH) {
                Text("Snap CAD-Lite & Unități", color = Color(0xFF94A3B8), fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = guides.gridSnapEnabled,
                        onClick = { onUpdateGuides(guides.copy(gridSnapEnabled = !guides.gridSnapEnabled)) },
                        label = { Text("Grid Snap", fontSize = 10.sp) },
                    )
                    FilterChip(
                        selected = guides.orthoLockEnabled,
                        onClick = { onUpdateGuides(guides.copy(orthoLockEnabled = !guides.orthoLockEnabled, isometric30LockEnabled = false)) },
                        label = { Text("Ortho X/Y", fontSize = 10.sp) },
                    )
                    FilterChip(
                        selected = guides.isometric30LockEnabled,
                        onClick = { onUpdateGuides(guides.copy(isometric30LockEnabled = !guides.isometric30LockEnabled, orthoLockEnabled = false)) },
                        label = { Text("Iso 30° Lock", fontSize = 10.sp) },
                    )
                    FilterChip(
                        selected = guides.vertexSnapEnabled,
                        onClick = { onUpdateGuides(guides.copy(vertexSnapEnabled = !guides.vertexSnapEnabled)) },
                        label = { Text("Vertex Snap", fontSize = 10.sp) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MeasurementUnit.entries.forEach { u ->
                        FilterChip(
                            selected = guides.measurementUnit == u,
                            onClick = { onUpdateGuides(guides.copy(measurementUnit = u)) },
                            label = { Text(u.suffix, fontSize = 10.sp) },
                        )
                    }
                }
            }

            // Symmetry Guides (Drawing)
            if (profile.hasCapability(WorkspaceCapability.SYMMETRY_GUIDE)) {
                Text("Ghidaje de Simetrie (Live)", color = Color(0xFF94A3B8), fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SymmetryMode.entries.forEach { sm ->
                        FilterChip(
                            selected = symmetry.mode == sm,
                            onClick = { onUpdateSymmetry(symmetry.copy(mode = sm)) },
                            label = { Text(sm.labelRo, fontSize = 10.sp) },
                        )
                    }
                }
                if (symmetry.mode == SymmetryMode.RADIAL || symmetry.mode == SymmetryMode.MANDALA_KALEIDOSCOPE) {
                    StudioSliderRow("Axe Radiale", "${symmetry.radialAxes}", symmetry.radialAxes.toFloat(), 4f..16f) {
                        onUpdateSymmetry(symmetry.copy(radialAxes = it.toInt()))
                    }
                }

                // Drawing Pro Tools (ColorDrop, Liquify, Bézier, Reference Window)
                Text("Unelte Pro Artă & Vector", color = Color(0xFF94A3B8), fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = false, onClick = { onSelectProTool(BrushTool.FLOOD_FILL); onClose() }, label = { Text("🪣 ColorDrop Fill", fontSize = 10.sp) })
                    FilterChip(selected = false, onClick = { onSelectProTool(BrushTool.LIQUIFY_TOOL); onClose() }, label = { Text("🌊 Liquify", fontSize = 10.sp) })
                    FilterChip(selected = false, onClick = { onSelectProTool(BrushTool.BEZIER_PEN); onClose() }, label = { Text("⌒ Bézier Pen", fontSize = 10.sp) })
                    FilterChip(selected = false, onClick = { onSelectProTool(BrushTool.GRADIENT_TOOL); onClose() }, label = { Text("◧ Gradient", fontSize = 10.sp) })
                    FilterChip(
                        selected = guides.referenceWindowVisible,
                        onClick = { onUpdateGuides(guides.copy(referenceWindowVisible = !guides.referenceWindowVisible)) },
                        label = { Text("🖼 Reference Window", fontSize = 10.sp) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    LiquifyMode.entries.forEach { lm ->
                        FilterChip(
                            selected = guides.liquifyMode == lm,
                            onClick = { onUpdateGuides(guides.copy(liquifyMode = lm)) },
                            label = { Text(lm.labelRo, fontSize = 9.sp) },
                        )
                    }
                }
                StudioSliderRow("Toleranță ColorDrop", "${(guides.floodFillTolerance * 100).toInt()}%", guides.floodFillTolerance, 0.05f..0.80f) {
                    onUpdateGuides(guides.copy(floodFillTolerance = it))
                }
            }

            // GPU O(1) Dynamic Grids
            if (profile.hasCapability(WorkspaceCapability.DYNAMIC_GRIDS)) {
                Text("Grile Dinamice GPU O(1) LOD", color = Color(0xFF94A3B8), fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf(
                        DynamicGridType.NONE to "Fără",
                        DynamicGridType.DOTS to "Puncte",
                        DynamicGridType.SQUARES to "Pătrățele",
                        DynamicGridType.MILLIMETER to "Milimetric",
                        DynamicGridType.ISOMETRIC_30 to "Izometric 30°",
                        DynamicGridType.PERSPECTIVE_1PT to "Persp 1pt",
                        DynamicGridType.PERSPECTIVE_2PT to "Persp 2pt",
                        DynamicGridType.PERSPECTIVE_3PT to "Persp 3pt",
                    ).forEach { (gt, lbl) ->
                        FilterChip(
                            selected = grid.type == gt,
                            onClick = { onUpdateGrid(grid.copy(type = gt)) },
                            label = { Text(lbl, fontSize = 10.sp) },
                        )
                    }
                }
                StudioSliderRow("Spațiere Grilă", "${grid.spacingWorld.toInt()} px", grid.spacingWorld, 16f..120f) {
                    onUpdateGrid(grid.copy(spacingWorld = it))
                }
            }
        }
    }
}

/**
 * LEVEL 2 — Grouped Drawer 3: Insert & Smart Popover
 * Text Box, Shapes, Import PDF/DOCX/Image, Math Notes (fx), AI Explain/Summarize,
 * Smart Tape, Audio Sync, Margin Expansion, Scenes & Reference Window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsertSmartPopover(
    profile: WorkspaceToolProfile,
    isAudioRecording: Boolean,
    sceneCount: Int,
    onInsertText: () -> Unit,
    onInsertShape: (ShapeType) -> Unit,
    onImportFile: () -> Unit,
    onOpenMath: () -> Unit,
    onOpenAi: () -> Unit,
    onSelectSmartTape: () -> Unit,
    onToggleAudioRecord: () -> Unit,
    onPlayAudio: () -> Unit,
    onSaveScene: () -> Unit,
    onNextScene: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(320.dp)
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF5161820),
        shadowElevation = 16.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("✨ Inserează & Smart AI", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onClose) { Text("×", color = Color(0xFF94A3B8), fontSize = 16.sp) }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = false, onClick = { onOpenAi(); onClose() }, label = { Text("✨ AI Explain / Summarize", fontSize = 11.sp) })
                if (profile.hasCapability(WorkspaceCapability.MATH_FX)) {
                    FilterChip(selected = false, onClick = { onOpenMath(); onClose() }, label = { Text("fx Math Notes", fontSize = 11.sp) })
                }
                FilterChip(selected = false, onClick = { onInsertText(); onClose() }, label = { Text("T Text Box", fontSize = 11.sp) })
                FilterChip(selected = false, onClick = { onImportFile(); onClose() }, label = { Text("📄 Import PDF/DOCX/Img", fontSize = 11.sp) })
                if (profile.hasCapability(WorkspaceCapability.SMART_TAPE)) {
                    FilterChip(selected = false, onClick = { onSelectSmartTape(); onClose() }, label = { Text("▭ Smart Tape", fontSize = 11.sp) })
                }
            }

            Text("Inserează Formă Vectorială", color = Color(0xFF94A3B8), fontSize = 11.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    ShapeType.RECTANGLE to "▭ Dreptunghi",
                    ShapeType.SQUARE to "□ Pătrat",
                    ShapeType.CIRCLE to "◯ Cerc",
                    ShapeType.TRIANGLE to "△ Triunghi",
                    ShapeType.ARROW to "↗ Săgeată",
                ).forEach { (st, lbl) ->
                    FilterChip(selected = false, onClick = { onInsertShape(st); onClose() }, label = { Text(lbl, fontSize = 10.sp) })
                }
            }

            if (profile.hasCapability(WorkspaceCapability.AUDIO_SYNC)) {
                Text("Audio Sync (Caiet)", color = Color(0xFF94A3B8), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onToggleAudioRecord,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isAudioRecording) Color(0xFFEF4444) else ElectricViolet,
                        ),
                    ) { Text(if (isAudioRecording) "⏹ Stop Rec" else "🎙 Înregistrează", fontSize = 11.sp) }
                    TextButton(onClick = onPlayAudio) { Text("▶ Redă Audio", color = Color.White, fontSize = 11.sp) }
                }
            } else {
                Text("Scene Prezentare (Endless Canvas)", color = Color(0xFF94A3B8), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = false, onClick = { onSaveScene(); onClose() }, label = { Text("+ Salvează Scena", fontSize = 11.sp) })
                    if (sceneCount > 0) {
                        FilterChip(selected = false, onClick = { onNextScene(); onClose() }, label = { Text("▶ Următoarea ($sceneCount)", fontSize = 11.sp) })
                    }
                }
            }
        }
    }
}

/**
 * Floating Mini Reference Window for Drawing mode (shows full-canvas live overview while working zoomed in).
 */
@Composable
fun ReferenceCanvasWindow(
    contentBounds: BoundingBox?,
    viewport: CameraViewport,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(176.dp)
            .border(1.dp, ElectricViolet.copy(alpha = 0.65f), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = XiaomiDockBg,
        shadowElevation = 10.dp,
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🖼 Reference • ${(viewport.zoom * 100).toInt()}%", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text("×", color = Color(0xFF94A3B8), fontSize = 13.sp, modifier = Modifier.clickable(onClick = onClose))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(98.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0D0E12)),
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val vis = viewport.visibleWorldBounds(viewportWidthPx, viewportHeightPx)
                    val world = contentBounds?.union(vis)?.expandBy(120f) ?: vis.expandBy(200f)
                    val ww = world.width.coerceAtLeast(1f)
                    val wh = world.height.coerceAtLeast(1f)
                    if (contentBounds != null) {
                        drawRect(
                            color = Color(0x6694A3B8),
                            topLeft = Offset(((contentBounds.minX - world.minX) / ww) * size.width, ((contentBounds.minY - world.minY) / wh) * size.height),
                            size = Size(((contentBounds.width / ww) * size.width).coerceAtLeast(8f), ((contentBounds.height / wh) * size.height).coerceAtLeast(8f)),
                        )
                    }
                    drawRect(
                        color = ElectricViolet,
                        topLeft = Offset(((vis.minX - world.minX) / ww) * size.width, ((vis.minY - world.minY) / wh) * size.height),
                        size = Size(((vis.width / ww) * size.width).coerceAtLeast(12f), ((vis.height / wh) * size.height).coerceAtLeast(12f)),
                        style = Stroke(width = 2f),
                    )
                }
            }
        }
    }
}
