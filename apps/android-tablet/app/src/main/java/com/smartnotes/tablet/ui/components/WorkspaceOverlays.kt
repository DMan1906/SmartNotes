package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.grid.DynamicGridType
import com.smartnotes.engine.grid.GridConfig
import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.CanvasLayer
import com.smartnotes.engine.stylus.HyperOsDiagnosticSnapshot
import com.smartnotes.tablet.R
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark

/**
 * Full Layer Manager Panel: Add, Rename, Duplicate, Delete, Move Up/Down reorder,
 * Lock, Visibility, Opacity, Blend Modes, Alpha Lock, Clipping Mask, Reference Layer, Merge Down.
 */
@Composable
fun LayersPanel(
    layers: List<CanvasLayer>,
    activeLayerId: String,
    onAddLayer: () -> Unit,
    onSelectLayer: (String) -> Unit,
    onRenameLayer: (String, String) -> Unit,
    onDuplicateLayer: (String) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onMoveLayer: (fromIndex: Int, toIndex: Int) -> Unit,
    onToggleVisibility: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onOpacityChange: (String, Float) -> Unit,
    onBlendModeCycle: (String, BlendModeType) -> Unit,
    onToggleAlphaLock: (String) -> Unit,
    onToggleClippingMask: (String) -> Unit,
    onToggleReference: (String) -> Unit,
    onMergeDown: (String) -> Unit,
    onLayerHsbChange: (layerId: String, hueDeg: Float, sat: Float, bright: Float) -> Unit = { _, _, _, _ -> },
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var renameTarget by remember { mutableStateOf<CanvasLayer?>(null) }
    var renameText by remember { mutableStateOf("") }

    Surface(
        modifier = modifier
            .width(320.dp)
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        color = GlassSurfaceDark,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${stringResource(R.string.layers_title)} (${layers.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Row {
                    TextButton(onClick = onAddLayer) {
                        Text("+ Layer", color = ElectricViolet, fontSize = 12.sp)
                    }
                    TextButton(onClick = onClose) { Text("×", color = Color.LightGray) }
                }
            }

            LazyColumn(
                modifier = Modifier.height(340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(layers.reversed(), key = { it.layerId }) { layer ->
                    val selected = layer.layerId == activeLayerId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) ElectricViolet.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.05f),
                            )
                            .border(
                                width = 1.dp,
                                color = if (selected) ElectricViolet else Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelectLayer(layer.layerId) }
                            .padding(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = layer.name,
                                color = Color.White,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        renameTarget = layer
                                        renameText = layer.name
                                    },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (layer.order < layers.lastIndex) {
                                    Text(
                                        "↑",
                                        color = Color.LightGray,
                                        modifier = Modifier
                                            .clickable { onMoveLayer(layer.order, layer.order + 1) }
                                            .padding(4.dp),
                                    )
                                }
                                if (layer.order > 0) {
                                    Text(
                                        "↓",
                                        color = Color.LightGray,
                                        modifier = Modifier
                                            .clickable { onMoveLayer(layer.order, layer.order - 1) }
                                            .padding(4.dp),
                                    )
                                }
                                Text(
                                    if (layer.locked) "🔒" else "🔓",
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clickable { onToggleLock(layer.layerId) }
                                        .padding(4.dp),
                                )
                                Text(
                                    if (layer.visible) "👁" else "🚫",
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clickable { onToggleVisibility(layer.layerId) }
                                        .padding(4.dp),
                                )
                            }
                        }

                        Slider(
                            value = layer.opacity,
                            onValueChange = { onOpacityChange(layer.layerId, it) },
                            valueRange = 0f..1f,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            val nextBlend = BlendModeType.entries[
                                (layer.blendMode.ordinal + 1) % BlendModeType.entries.size
                            ]
                            FilterChip(
                                selected = layer.blendMode != BlendModeType.NORMAL,
                                onClick = { onBlendModeCycle(layer.layerId, nextBlend) },
                                label = { Text(layer.blendMode.labelRo, fontSize = 10.sp) },
                            )
                            FilterChip(
                                selected = layer.alphaLock,
                                onClick = { onToggleAlphaLock(layer.layerId) },
                                label = { Text("α", fontSize = 10.sp) },
                            )
                            FilterChip(
                                selected = layer.clippingMask,
                                onClick = { onToggleClippingMask(layer.layerId) },
                                label = { Text("Clip", fontSize = 10.sp) },
                            )
                            FilterChip(
                                selected = layer.isReferenceLayer,
                                onClick = { onToggleReference(layer.layerId) },
                                label = { Text("Ref", fontSize = 10.sp) },
                            )
                        }

                        if (selected) {
                            Text(
                                "HSB: H=${layer.hueShiftDeg.toInt()}° • S=${(layer.saturationScale * 100).toInt()}% • B=${(layer.brightnessShift * 100).toInt()}%",
                                color = Color(0xFF94A3B8),
                                fontSize = 9.sp,
                            )
                            Slider(
                                value = layer.hueShiftDeg,
                                onValueChange = { onLayerHsbChange(layer.layerId, it, layer.saturationScale, layer.brightnessShift) },
                                valueRange = -180f..180f,
                                modifier = Modifier.height(22.dp),
                            )
                            Slider(
                                value = layer.saturationScale,
                                onValueChange = { onLayerHsbChange(layer.layerId, layer.hueShiftDeg, it, layer.brightnessShift) },
                                valueRange = 0f..2f,
                                modifier = Modifier.height(22.dp),
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { onDuplicateLayer(layer.layerId) }) {
                                Text("Duplică", fontSize = 10.sp)
                            }
                            if (layer.order > 0) {
                                TextButton(onClick = { onMergeDown(layer.layerId) }) {
                                    Text(stringResource(R.string.merge_down), fontSize = 10.sp)
                                }
                            }
                            if (layers.size > 1) {
                                TextButton(onClick = { onDeleteLayer(layer.layerId) }) {
                                    Text("Șterge", fontSize = 10.sp, color = Color(0xFFF87171))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Redenumește Layer") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    if (renameText.isNotBlank()) onRenameLayer(target.layerId, renameText.trim())
                    renameTarget = null
                }) { Text("Salvează") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Anulează") } },
        )
    }
}

/**
 * Dynamic Non-Exportable Grid Configuration Popover (Dots, Squares, Isometric 30°, 1/2/3-pt Perspective).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GridConfigPopover(
    config: GridConfig,
    onUpdate: (GridConfig) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(300.dp)
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        color = GlassSurfaceDark,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Grile Dinamice (Non-exportabile)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                TextButton(onClick = onClose) { Text("×", color = Color.LightGray) }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    DynamicGridType.NONE to "Fără",
                    DynamicGridType.DOTS to "Puncte",
                    DynamicGridType.SQUARES to "Pătrățele",
                    DynamicGridType.MILLIMETER to "Milimetric",
                    DynamicGridType.RULED to "Liniat",
                    DynamicGridType.ISOMETRIC_30 to "Izometric 30°",
                    DynamicGridType.PERSPECTIVE_1PT to "Persp. 1pt",
                    DynamicGridType.PERSPECTIVE_2PT to "Persp. 2pt",
                    DynamicGridType.PERSPECTIVE_3PT to "Persp. 3pt",
                ).forEach { (type, lbl) ->
                    FilterChip(
                        selected = config.type == type,
                        onClick = { onUpdate(config.copy(type = type)) },
                        label = { Text(lbl, fontSize = 10.sp) },
                    )
                }
            }

            Text("Densitate / Spațiere: ${config.spacingWorld.toInt()} px", color = Color.LightGray, fontSize = 11.sp)
            Slider(
                value = config.spacingWorld,
                onValueChange = { onUpdate(config.copy(spacingWorld = it)) },
                valueRange = 16f..120f,
            )

            Text("Opacitate Grilă: ${(config.opacity * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
            Slider(
                value = config.opacity,
                onValueChange = { onUpdate(config.copy(opacity = it)) },
                valueRange = 0.05f..0.85f,
            )
        }
    }
}

/**
 * Settings -> HyperOS Xiaomi Focus Pen Pro Live Sensor Diagnostic Panel
 * with Game Turbo constant-pressure warning.
 */
@Composable
fun HyperOsDiagnosticPanel(
    snapshot: HyperOsDiagnosticSnapshot,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .width(360.dp)
            .border(1.dp, ElectricViolet.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = GlassSurfaceDark,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.focus_pen_diagnostics),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            Text(
                text = "${stringResource(R.string.pressure_levels_label)}: ${snapshot.pressureLevel16384} / 16384 (${"%.4f".format(snapshot.rawPressure)})",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
            Text(
                text = "${stringResource(R.string.tilt_label)}: ${"%.1f".format(snapshot.tiltDegrees)}°",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
            Text(
                text = "${stringResource(R.string.barrel_roll_label)}: ${"%.1f".format(snapshot.barrelRollDegrees)}°",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
            Text(
                text = "${stringResource(R.string.last_gesture_label)}: ${snapshot.lastGestureLabel} (key=${snapshot.lastKeyCode ?: "-"})",
                color = Color.LightGray,
                fontSize = 12.sp,
            )

            if (snapshot.gameTurboInterferenceSuspected) {
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x55EF4444))
                        .border(1.dp, Color(0xFFEF4444), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.game_turbo_warning),
                        color = Color(0xFFFCA5A5),
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Button(onClick = onClose, modifier = Modifier.align(Alignment.End)) {
                Text("OK")
            }
        }
    }
}
