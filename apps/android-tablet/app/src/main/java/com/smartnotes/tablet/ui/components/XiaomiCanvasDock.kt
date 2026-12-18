package com.smartnotes.tablet.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.brush.ToolIconShape
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.SketchSubMode
import com.smartnotes.tablet.data.local.DocumentEntity
import com.smartnotes.tablet.ui.theme.ElectricViolet

val XiaomiDockBg = Color(0xEB1C1E24)
val XiaomiDockBorder = Color(0xFF2E323C)

/**
 * LEVEL 1 — Ultra-Slim Top Bar (Xiaomi Canvas style):
 * Left: Back, compact tabs, discreet mode pill (+ Artsy|Engineering toggle ONLY in SKETCH).
 * Right: MAX 4 clean icon actions (Layers/Pages, AI & Smart, Precision/Export, More).
 */
@Composable
fun ProStudioTopBar(
    openTabs: List<DocumentEntity>,
    activeDocumentId: String?,
    mode: DocumentMode,
    sketchSubMode: SketchSubMode,
    modeBadge: String,
    pageCount: Int,
    onBackToLibrary: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTabRequest: () -> Unit,
    onSelectSketchSubMode: (SketchSubMode) -> Unit,
    onToggleLayersOrPages: () -> Unit,
    onToggleInsertSmart: () -> Unit,
    onTogglePrecisionOrShare: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFocusMode: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onToggleDockEdge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var moreExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xE813151B))
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Back button (48dp-friendly touch target)
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .clickable(onClick = onBackToLibrary)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("←", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }

        // Compact Tabs strip
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            openTabs.forEach { tab ->
                val active = tab.id == activeDocumentId
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) ElectricViolet.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.05f))
                        .border(1.dp, if (active) ElectricViolet.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onSelectTab(tab.id) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tab.title,
                        color = if (active) Color.White else Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (openTabs.size > 1) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "×",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { onCloseTab(tab.id) },
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .clickable(onClick = onNewTabRequest)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("+", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Discreet Mode Pill (+ compact Artsy | Engineering toggle ONLY in SKETCH)
        if (mode == DocumentMode.SKETCH) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1E2029))
                    .border(1.dp, XiaomiDockBorder, RoundedCornerShape(12.dp))
                    .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(SketchSubMode.ARTSY to "Artsy", SketchSubMode.ENGINEERING to "Eng").forEach { (sub, lbl) ->
                    val sel = sketchSubMode == sub
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (sel) ElectricViolet else Color.Transparent)
                            .clickable { onSelectSketchSubMode(sub) }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = lbl,
                            color = if (sel) Color.White else Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElectricViolet.copy(alpha = 0.18f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(modeBadge, color = ElectricViolet, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        // RIGHT SIDE: Strictly MAX 4 clean icon buttons!
        // 1. Layers (Sketch/Drawing) or Pagini (Notebook)
        TopBarIconPill(
            label = if (mode == DocumentMode.NOTEBOOK) "▤ $pageCount" else "▤",
            onClick = onToggleLayersOrPages,
        )
        // 2. AI & Smart / Insert
        TopBarIconPill(
            label = "✨",
            accent = true,
            onClick = onToggleInsertSmart,
        )
        // 3. Precision & Guides (Sketch/Drawing) OR Export/Share (Notebook)
        TopBarIconPill(
            label = if (mode == DocumentMode.NOTEBOOK) "⤴" else "📐",
            onClick = onTogglePrecisionOrShare,
        )
        // 4. More Menu (⋮)
        Box {
            TopBarIconPill(label = "⋮", onClick = { moreExpanded = true })
            DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("Focus Mode (Canvas 100%)") },
                    onClick = { moreExpanded = false; onToggleFocusMode() },
                )
                DropdownMenuItem(
                    text = { Text("Mută Dock (Sus / Jos)") },
                    onClick = { moreExpanded = false; onToggleDockEdge() },
                )
                DropdownMenuItem(
                    text = { Text("Diagnostic Focus Pen Pro") },
                    onClick = { moreExpanded = false; onOpenDiagnostics() },
                )
                DropdownMenuItem(
                    text = { Text("Setări") },
                    onClick = { moreExpanded = false; onOpenSettings() },
                )
            }
        }
    }
}

@Composable
private fun TopBarIconPill(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 42.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) ElectricViolet.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) ElectricViolet else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * LEVEL 1 — Bottom Floating Pill Dock (Xiaomi Canvas style):
 * Undo/Redo + MAX 6–7 customizable vertical expressive tool icons (each elevated when selected
 * & displaying its own independent color) + 4 quick color swatches + Rainbow Color Wheel + ⋮ More.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun XiaomiCanvasPillDock(
    dockSlots: List<BrushTool>,
    activeTool: BrushTool,
    toolConfigs: Map<BrushTool, ToolConfig>,
    quickColors: List<String>,
    canUndo: Boolean,
    canRedo: Boolean,
    autoMinimiseDock: Boolean,
    drawWithFingers: Boolean,
    isMinimisedWhileDrawing: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToolTap: (slotIndex: Int, tool: BrushTool) -> Unit,
    onToolLongPress: (slotIndex: Int, tool: BrushTool) -> Unit,
    onQuickColorTap: (String) -> Unit,
    onQuickColorLongPress: (Int) -> Unit,
    onToggleColorWheel: () -> Unit,
    onInsertText: () -> Unit,
    onInsertShape: () -> Unit,
    onToggleAutoMinimise: (Boolean) -> Unit,
    onToggleDrawWithFingers: (Boolean) -> Unit,
    onOpenStylusSettings: () -> Unit,
    onToggleDockEdge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dockMoreOpen by remember { mutableStateOf(false) }

    if (isMinimisedWhileDrawing && autoMinimiseDock) {
        Surface(
            modifier = modifier
                .border(1.dp, XiaomiDockBorder, RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = XiaomiDockBg.copy(alpha = 0.65f),
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.35f)),
                )
            }
        }
        return
    }

    val activeConfig = toolConfigs[activeTool] ?: ProBrushEngine.defaultToolConfig(activeTool)
    val activeColorHex = activeConfig.colorHex

    Surface(
        modifier = modifier
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(28.dp)),
        shape = RoundedCornerShape(28.dp),
        color = XiaomiDockBg,
        shadowElevation = 10.dp,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            // Discreet top drag handle (tap/drag to switch dock edge)
            Box(
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.24f))
                    .clickable(onClick = onToggleDockEdge),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. Circular Undo / Redo
                CircularDockIconButton(symbol = "↶", enabled = canUndo, onClick = onUndo)
                CircularDockIconButton(symbol = "↷", enabled = canRedo, onClick = onRedo)

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(28.dp)
                        .background(Color.White.copy(alpha = 0.12f)),
                )

                // 2. MAX 6–7 Vertical Expressive Tool Slots (independent colors + elevation animation)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    dockSlots.take(7).forEachIndexed { idx, slotTool ->
                        val isEraserGroup = (slotTool == BrushTool.ERASER_STROKE || slotTool == BrushTool.ERASER_PARTIAL || slotTool == BrushTool.KNEADED_ERASER)
                        val isSelected = activeTool == slotTool ||
                            (isEraserGroup && (activeTool == BrushTool.ERASER_STROKE || activeTool == BrushTool.ERASER_PARTIAL || activeTool == BrushTool.KNEADED_ERASER))
                        val cfg = toolConfigs[if (isSelected) activeTool else slotTool]
                            ?: ProBrushEngine.defaultToolConfig(slotTool)
                        val liftDp by animateDpAsState(
                            targetValue = if (isSelected) (-11).dp else 0.dp,
                            animationSpec = tween(durationMillis = 160),
                            label = "toolLift",
                        )

                        Box(
                            modifier = Modifier
                                .offset(y = liftDp)
                                .size(width = 38.dp, height = 46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .combinedClickable(
                                    onClick = { onToolTap(idx, slotTool) },
                                    onLongClick = { onToolLongPress(idx, slotTool) },
                                ),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            VerticalToolIcon(
                                iconShape = ProBrushEngine.iconShapeFor(if (isSelected) activeTool else slotTool),
                                tintColor = Color(ColorMath.hexToArgbInt(cfg.colorHex)),
                                isSelected = isSelected,
                                modifier = Modifier.size(width = 32.dp, height = 42.dp),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(28.dp)
                        .background(Color.White.copy(alpha = 0.12f)),
                )

                // 3. Quick Color Swatches (4 dots) + Rainbow Color Wheel
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    quickColors.take(4).forEachIndexed { cIdx, hex ->
                        val isCurrent = hex.equals(activeColorHex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(ColorMath.hexToArgbInt(hex)))
                                .border(
                                    width = if (isCurrent) 2.5.dp else 1.dp,
                                    color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.28f),
                                    shape = CircleShape,
                                )
                                .combinedClickable(
                                    onClick = { onQuickColorTap(hex) },
                                    onLongClick = { onQuickColorLongPress(cIdx) },
                                ),
                        )
                    }

                    // Rainbow Color Wheel button
                    val customActive = quickColors.take(4).none { it.equals(activeColorHex, ignoreCase = true) }
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (customActive) 2.5.dp else 1.2.dp,
                                color = if (customActive) Color.White else Color.White.copy(alpha = 0.35f),
                                shape = CircleShape,
                            )
                            .clickable(onClick = onToggleColorWheel),
                    ) {
                        Canvas(modifier = Modifier.matchParentSize()) {
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
                                ),
                            )
                            drawCircle(
                                color = Color(ColorMath.hexToArgbInt(activeColorHex)),
                                radius = size.minDimension * 0.24f,
                            )
                        }
                    }
                }

                // 4. Dock More Menu (⋮)
                Box {
                    CircularDockIconButton(symbol = "⋮", enabled = true, onClick = { dockMoreOpen = true })
                    DropdownMenu(expanded = dockMoreOpen, onDismissRequest = { dockMoreOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Inserează Text") },
                            onClick = { dockMoreOpen = false; onInsertText() },
                        )
                        DropdownMenuItem(
                            text = { Text("Inserează Formă") },
                            onClick = { dockMoreOpen = false; onInsertShape() },
                        )
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Auto-minimise dock", modifier = Modifier.weight(1f))
                                    Switch(checked = autoMinimiseDock, onCheckedChange = onToggleAutoMinimise)
                                }
                            },
                            onClick = { onToggleAutoMinimise(!autoMinimiseDock) },
                        )
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Draw with fingers", modifier = Modifier.weight(1f))
                                    Switch(checked = drawWithFingers, onCheckedChange = onToggleDrawWithFingers)
                                }
                            },
                            onClick = { onToggleDrawWithFingers(!drawWithFingers) },
                        )
                        DropdownMenuItem(
                            text = { Text("Setări Stylus (Focus Pen Pro)") },
                            onClick = { dockMoreOpen = false; onOpenStylusSettings() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CircularDockIconButton(
    symbol: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (enabled) 0.09f else 0.03f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.30f),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Expressive vertical skeuomorphic/vector tool illustration (Xiaomi Canvas style).
 * Every tool has a distinct physical tip silhouette and shows its own saved color live!
 */
@Composable
fun VerticalToolIcon(
    iconShape: ToolIconShape,
    tintColor: Color,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val bodyColor = if (isSelected) Color(0xFF3A3F4D) else Color(0xFF2B2F3A)
        val metalColor = Color(0xFFCBD5E1)

        when (iconShape) {
            ToolIconShape.BALLPOINT, ToolIconShape.GEL_PEN -> {
                // Fine needle tip + tapered barrel + colored grip band
                val tip = Path().apply {
                    moveTo(cx, h * 0.06f)
                    lineTo(cx + w * 0.16f, h * 0.34f)
                    lineTo(cx - w * 0.16f, h * 0.34f)
                    close()
                }
                drawPath(tip, metalColor)
                drawCircle(tintColor, radius = w * 0.07f, center = Offset(cx, h * 0.08f))
                drawRoundRect(bodyColor, Offset(cx - w * 0.18f, h * 0.34f), Size(w * 0.36f, h * 0.64f), CornerRadius(4f, 4f))
                drawRect(tintColor, Offset(cx - w * 0.18f, h * 0.44f), Size(w * 0.36f, h * 0.16f))
            }

            ToolIconShape.FOUNTAIN_NIB, ToolIconShape.GPEN_NIB, ToolIconShape.CALLIGRAPHY_FLAT -> {
                // Iconic split metallic fountain nib with breather hole + colored barrel collar
                val nib = Path().apply {
                    moveTo(cx, h * 0.04f)
                    lineTo(cx + w * 0.22f, h * 0.28f)
                    lineTo(cx + w * 0.15f, h * 0.44f)
                    lineTo(cx - w * 0.15f, h * 0.44f)
                    lineTo(cx - w * 0.22f, h * 0.28f)
                    close()
                }
                drawPath(nib, metalColor)
                drawLine(Color(0xFF1C1E24), Offset(cx, h * 0.06f), Offset(cx, h * 0.28f), strokeWidth = 1.6f)
                drawCircle(Color(0xFF1C1E24), radius = w * 0.055f, center = Offset(cx, h * 0.28f))
                drawRoundRect(tintColor, Offset(cx - w * 0.20f, h * 0.44f), Size(w * 0.40f, h * 0.54f), CornerRadius(5f, 5f))
                drawRect(Color.White.copy(alpha = 0.25f), Offset(cx - w * 0.20f, h * 0.44f), Size(w * 0.40f, h * 0.07f))
            }

            ToolIconShape.WOOD_PENCIL, ToolIconShape.MECHANICAL_PENCIL -> {
                // Sharpened wooden cone + colored graphite lead + fluted body
                val wood = Path().apply {
                    moveTo(cx, h * 0.05f)
                    lineTo(cx + w * 0.20f, h * 0.34f)
                    lineTo(cx - w * 0.20f, h * 0.34f)
                    close()
                }
                drawPath(wood, if (iconShape == ToolIconShape.WOOD_PENCIL) Color(0xFFE7C496) else metalColor)
                val lead = Path().apply {
                    moveTo(cx, h * 0.05f)
                    lineTo(cx + w * 0.09f, h * 0.18f)
                    lineTo(cx - w * 0.09f, h * 0.18f)
                    close()
                }
                drawPath(lead, tintColor)
                drawRoundRect(bodyColor, Offset(cx - w * 0.20f, h * 0.34f), Size(w * 0.40f, h * 0.64f), CornerRadius(3f, 3f))
                drawRect(tintColor, Offset(cx - w * 0.20f, h * 0.38f), Size(w * 0.40f, h * 0.14f))
            }

            ToolIconShape.CHARCOAL_STICK -> {
                // Rough textured charcoal block stick with colored band
                drawRoundRect(Color(0xFF475569), Offset(cx - w * 0.22f, h * 0.12f), Size(w * 0.44f, h * 0.84f), CornerRadius(4f, 4f))
                drawRect(tintColor, Offset(cx - w * 0.22f, h * 0.12f), Size(w * 0.44f, h * 0.22f))
                drawRect(Color(0xFF1E293B), Offset(cx - w * 0.22f, h * 0.42f), Size(w * 0.44f, h * 0.32f))
            }

            ToolIconShape.HIGHLIGHTER_CHISEL, ToolIconShape.MARKER_CHISEL -> {
                // Diagonal beveled chisel tip + chunky marker body
                val chisel = Path().apply {
                    moveTo(cx - w * 0.16f, h * 0.18f)
                    lineTo(cx + w * 0.16f, h * 0.07f)
                    lineTo(cx + w * 0.18f, h * 0.32f)
                    lineTo(cx - w * 0.18f, h * 0.32f)
                    close()
                }
                drawPath(chisel, tintColor)
                drawRoundRect(bodyColor, Offset(cx - w * 0.26f, h * 0.32f), Size(w * 0.52f, h * 0.66f), CornerRadius(6f, 6f))
                drawRect(tintColor.copy(alpha = 0.85f), Offset(cx - w * 0.26f, h * 0.48f), Size(w * 0.52f, h * 0.16f))
            }

            ToolIconShape.WATERCOLOR_BRUSH, ToolIconShape.BRUSH_PEN -> {
                // Soft tapered teardrop bristle tip + metallic ferrule + colored handle
                val bristles = Path().apply {
                    moveTo(cx, h * 0.04f)
                    cubicTo(cx + w * 0.26f, h * 0.20f, cx + w * 0.20f, h * 0.36f, cx + w * 0.14f, h * 0.40f)
                    lineTo(cx - w * 0.14f, h * 0.40f)
                    cubicTo(cx - w * 0.20f, h * 0.36f, cx - w * 0.26f, h * 0.20f, cx, h * 0.04f)
                    close()
                }
                drawPath(bristles, tintColor)
                drawRect(metalColor, Offset(cx - w * 0.16f, h * 0.40f), Size(w * 0.32f, h * 0.14f))
                drawRoundRect(bodyColor, Offset(cx - w * 0.15f, h * 0.54f), Size(w * 0.30f, h * 0.44f), CornerRadius(5f, 5f))
            }

            ToolIconShape.OIL_BRUSH, ToolIconShape.PALETTE_KNIFE -> {
                // Flat bristle tuft + ferrule
                drawRoundRect(tintColor, Offset(cx - w * 0.24f, h * 0.08f), Size(w * 0.48f, h * 0.28f), CornerRadius(4f, 4f))
                drawRect(metalColor, Offset(cx - w * 0.22f, h * 0.36f), Size(w * 0.44f, h * 0.14f))
                drawRoundRect(bodyColor, Offset(cx - w * 0.16f, h * 0.50f), Size(w * 0.32f, h * 0.48f), CornerRadius(4f, 4f))
            }

            ToolIconShape.AIRBRUSH_NOZZLE, ToolIconShape.NEON_WAND, ToolIconShape.SPRAY_TEXTURE -> {
                // Soft glowing spray cloud above nozzle
                drawCircle(
                    brush = Brush.radialGradient(listOf(tintColor.copy(alpha = 0.85f), Color.Transparent), Offset(cx, h * 0.18f), w * 0.38f),
                    radius = w * 0.38f,
                    center = Offset(cx, h * 0.18f),
                )
                val nozzle = Path().apply {
                    moveTo(cx, h * 0.22f)
                    lineTo(cx + w * 0.20f, h * 0.46f)
                    lineTo(cx - w * 0.20f, h * 0.46f)
                    close()
                }
                drawPath(nozzle, metalColor)
                drawRoundRect(bodyColor, Offset(cx - w * 0.20f, h * 0.46f), Size(w * 0.40f, h * 0.52f), CornerRadius(5f, 5f))
                drawCircle(tintColor, radius = w * 0.09f, center = Offset(cx, h * 0.66f))
            }

            ToolIconShape.FINELINER, ToolIconShape.TECHNICAL_RULER_PEN -> {
                // Tubular precision technical pen needle
                drawLine(tintColor, Offset(cx, h * 0.05f), Offset(cx, h * 0.20f), strokeWidth = 2.6f, cap = StrokeCap.Round)
                drawRect(metalColor, Offset(cx - w * 0.09f, h * 0.20f), Size(w * 0.18f, h * 0.16f))
                drawRoundRect(bodyColor, Offset(cx - w * 0.18f, h * 0.36f), Size(w * 0.36f, h * 0.62f), CornerRadius(4f, 4f))
                drawRect(tintColor, Offset(cx - w * 0.18f, h * 0.44f), Size(w * 0.36f, h * 0.10f))
            }

            ToolIconShape.ERASER_BLOCK -> {
                // Classic angled rectangular pink/white studio eraser with sleeve
                drawRoundRect(Color(0xFFF472B6), Offset(cx - w * 0.28f, h * 0.12f), Size(w * 0.56f, h * 0.36f), CornerRadius(7f, 7f))
                drawRoundRect(Color(0xFF334155), Offset(cx - w * 0.28f, h * 0.44f), Size(w * 0.56f, h * 0.52f), CornerRadius(5f, 5f))
                drawLine(Color.White.copy(alpha = 0.45f), Offset(cx - w * 0.24f, h * 0.46f), Offset(cx + w * 0.24f, h * 0.46f), strokeWidth = 2f)
            }

            ToolIconShape.LASSO_LOOP -> {
                // Dashed semantic selection loop
                drawOval(
                    color = ElectricViolet,
                    topLeft = Offset(cx - w * 0.30f, h * 0.16f),
                    size = Size(w * 0.60f, h * 0.46f),
                    style = Stroke(width = 2.6f),
                )
                drawLine(Color.White, Offset(cx, h * 0.62f), Offset(cx + w * 0.16f, h * 0.88f), strokeWidth = 2.4f, cap = StrokeCap.Round)
            }

            ToolIconShape.SMART_TAPE_ROLL -> {
                // Violet study tape strip
                drawRoundRect(ElectricViolet, Offset(cx - w * 0.32f, h * 0.28f), Size(w * 0.64f, h * 0.42f), CornerRadius(6f, 6f))
                drawLine(Color.White.copy(alpha = 0.7f), Offset(cx - w * 0.18f, h * 0.49f), Offset(cx + w * 0.18f, h * 0.49f), strokeWidth = 2.2f)
            }

            ToolIconShape.SMUDGE_FINGER -> {
                // Soft blending teardrop / finger smudge icon
                drawCircle(tintColor.copy(alpha = 0.55f), radius = w * 0.28f, center = Offset(cx, h * 0.32f))
                drawRoundRect(metalColor, Offset(cx - w * 0.16f, h * 0.36f), Size(w * 0.32f, h * 0.56f), CornerRadius(12f, 12f))
            }

            ToolIconShape.DIMENSION_CALIPER -> {
                // Engineering dimension arrow |<--->|
                drawLine(Color(0xFF38BDF8), Offset(cx - w * 0.30f, h * 0.22f), Offset(cx - w * 0.30f, h * 0.72f), strokeWidth = 2.2f)
                drawLine(Color(0xFF38BDF8), Offset(cx + w * 0.30f, h * 0.22f), Offset(cx + w * 0.30f, h * 0.72f), strokeWidth = 2.2f)
                drawLine(Color.White, Offset(cx - w * 0.28f, h * 0.47f), Offset(cx + w * 0.28f, h * 0.47f), strokeWidth = 2.4f)
            }

            else -> {
                drawCircle(tintColor, radius = w * 0.24f, center = Offset(cx, h * 0.46f))
            }
        }
    }
}

/**
 * LEVEL 1C — Procreate-style Side Quick-Sliders (ONLY in SKETCH and DRAWING, hidden in Focus Mode):
 * Vertical Thickness slider + Eyedropper button + Vertical Opacity slider on the left edge.
 */
@Composable
fun ProSideQuickSliders(
    thickness: Float,
    minThickness: Float,
    maxThickness: Float,
    opacity: Float,
    eyedropperActive: Boolean,
    activeColorHex: String,
    onThicknessChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onToggleEyedropper: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = Color(ColorMath.hexToArgbInt(activeColorHex))
    Surface(
        modifier = modifier
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        color = XiaomiDockBg.copy(alpha = 0.82f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("${thickness.toInt()}", color = Color(0xFF94A3B8), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)

            // Vertical Thickness Track
            VerticalQuickTrack(
                fraction = ((thickness - minThickness) / (maxThickness - minThickness).coerceAtLeast(1f)).coerceIn(0f, 1f),
                fillColor = ElectricViolet,
                onFractionChange = { f -> onThicknessChange(minThickness + f * (maxThickness - minThickness)) },
            )

            // Center Eyedropper Button (comfortable touch target)
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (eyedropperActive) ElectricViolet else Color.White.copy(alpha = 0.10f))
                    .border(1.dp, activeColor.copy(alpha = 0.8f), CircleShape)
                    .clickable(onClick = onToggleEyedropper),
                contentAlignment = Alignment.Center,
            ) {
                Text("💧", fontSize = 14.sp)
            }

            // Vertical Opacity Track
            VerticalQuickTrack(
                fraction = opacity.coerceIn(0.05f, 1f),
                fillColor = activeColor,
                onFractionChange = { f -> onOpacityChange(f.coerceIn(0.05f, 1f)) },
            )

            Text("${(opacity * 100).toInt()}%", color = Color(0xFF94A3B8), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VerticalQuickTrack(
    fraction: Float,
    fillColor: Color,
    onFractionChange: (Float) -> Unit,
) {
    Box(
        modifier = Modifier
            .width(24.dp)
            .height(92.dp)
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    val f = 1f - (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                    onFractionChange(f)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.width(8.dp).height(88.dp)) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.14f),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            val fillH = size.height * fraction.coerceIn(0.05f, 1f)
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(0f, size.height - fillH),
                size = Size(size.width, fillH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            drawCircle(
                color = Color.White,
                radius = 5.5.dp.toPx(),
                center = Offset(size.width * 0.5f, (size.height - fillH).coerceIn(5.dp.toPx(), size.height - 5.dp.toPx())),
            )
        }
    }
}
