package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.brush.BrushPreset
import com.smartnotes.engine.color.ColorHarmonyMode
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.color.HsbColor
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.PressureCurve
import com.smartnotes.tablet.data.local.BrushPresetEntity
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Per-Brush Inspector Popover: Width, Opacity, Stabilizer, Pressure Curve,
 * Highlighter Auto-Straight, Eraser Whole vs Partial, and Save to Favorite Presets Bar.
 */
@Composable
fun BrushSettingsPopover(
    preset: BrushPreset,
    activeColorHex: String,
    highlighterAutoStraight: Boolean,
    onWidthChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onStabilizerChange: (Float) -> Unit,
    onPressureCurveChange: (PressureCurve) -> Unit,
    onHighlighterStraightToggle: (Boolean) -> Unit,
    onEraserModeChange: (BrushTool) -> Unit,
    onSaveFavoritePreset: (label: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var presetLabel by remember(preset.tool) { mutableStateOf("") }

    Surface(
        modifier = modifier
            .width(310.dp)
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
                Text(
                    text = "Setări Brush • ${preset.tool.name.replace('_', ' ')}",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
                TextButton(onClick = onClose) { Text("×", color = Color.LightGray, fontSize = 16.sp) }
            }

            if (preset.tool == BrushTool.ERASER_STROKE || preset.tool == BrushTool.ERASER_PARTIAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = preset.tool == BrushTool.ERASER_STROKE,
                        onClick = { onEraserModeChange(BrushTool.ERASER_STROKE) },
                        label = { Text("Trăsătură întreagă", fontSize = 11.sp) },
                    )
                    FilterChip(
                        selected = preset.tool == BrushTool.ERASER_PARTIAL,
                        onClick = { onEraserModeChange(BrushTool.ERASER_PARTIAL) },
                        label = { Text("Parțial / Precizie", fontSize = 11.sp) },
                    )
                }
            }

            Text("Grosime: ${"%.1f".format(preset.baseWidth)} pt", color = Color.LightGray, fontSize = 11.sp)
            Slider(value = preset.baseWidth, onValueChange = onWidthChange, valueRange = 1f..56f)

            Text("Opacitate: ${(preset.opacity * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
            Slider(value = preset.opacity, onValueChange = onOpacityChange, valueRange = 0.1f..1f)

            Text("Stabilizer / Smoothing: ${(preset.stabilizerStrength * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
            Slider(value = preset.stabilizerStrength, onValueChange = onStabilizerChange, valueRange = 0f..0.9f)

            Text("Curbă Presiune (16.384 niveluri)", color = Color.LightGray, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    PressureCurve.LINEAR to "Liniară",
                    PressureCurve.LOGARITHMIC to "Log (Soft)",
                    PressureCurve.EXPONENTIAL to "Exp (Ferm)",
                ).forEach { (curve, label) ->
                    FilterChip(
                        selected = preset.pressureCurve == curve,
                        onClick = { onPressureCurveChange(curve) },
                        label = { Text(label, fontSize = 10.sp) },
                    )
                }
            }

            if (preset.tool == BrushTool.HIGHLIGHTER) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Auto-linie dreaptă", color = Color.White, fontSize = 12.sp)
                    Switch(checked = highlighterAutoStraight, onCheckedChange = onHighlighterStraightToggle)
                }
            }

            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = presetLabel,
                    onValueChange = { presetLabel = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Ex: Stilou 3pt", fontSize = 11.sp) },
                )
                Button(
                    onClick = {
                        val finalLabel = presetLabel.trim().ifEmpty {
                            "${preset.tool.name.take(5)} ${preset.baseWidth.toInt()}pt"
                        }
                        onSaveFavoritePreset(finalLabel)
                        presetLabel = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                ) {
                    Text("★", fontSize = 14.sp)
                }
            }
        }
    }
}

/**
 * 1-Tap Favorite Brush Presets Bar persisted in Room SQLite.
 */
@Composable
fun FavoriteBrushPresetsBar(
    presets: List<BrushPresetEntity>,
    onApplyPreset: (BrushPresetEntity) -> Unit,
    onDeletePreset: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (presets.isEmpty()) return
    Surface(
        modifier = modifier
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = GlassSurfaceDark,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("★", color = Color(0xFFFBBF24), fontSize = 12.sp)
            presets.forEach { preset ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable { onApplyPreset(preset) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(Color(ColorMath.hexToArgbInt(preset.colorHex))),
                    )
                    Text(preset.label, color = Color.White, fontSize = 11.sp)
                    Text(
                        text = "×",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        modifier = Modifier.clickable { onDeletePreset(preset.id) },
                    )
                }
            }
        }
    }
}

/**
 * Interactive Hue Color Wheel + HSB/HEX input + Live Eyedropper button + Custom Saved Palettes.
 */
@Composable
fun EnhancedColorPickerPanel(
    activeColorHex: String,
    recentColors: List<String>,
    eyedropperActive: Boolean,
    onColorSelected: (String) -> Unit,
    onToggleEyedropper: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val initial = remember(activeColorHex) { ColorMath.hexToHsb(activeColorHex) }
    var hue by remember(activeColorHex) { mutableFloatStateOf(initial.hue) }
    var sat by remember(activeColorHex) { mutableFloatStateOf(initial.saturation) }
    var bri by remember(activeColorHex) { mutableFloatStateOf(initial.brightness) }
    var hexInput by remember(activeColorHex) { mutableStateOf(activeColorHex) }
    var harmonyMode by remember { mutableStateOf(ColorHarmonyMode.COMPLEMENTARY) }
    val harmonyColors = remember(activeColorHex, harmonyMode) { ColorMath.computeHarmony(activeColorHex, harmonyMode) }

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
                Text("Color Picker & Pipetă", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row {
                    FilterChip(
                        selected = eyedropperActive,
                        onClick = onToggleEyedropper,
                        label = { Text("💧 Pipetă", fontSize = 11.sp) },
                    )
                    TextButton(onClick = onClose) { Text("×", color = Color.LightGray) }
                }
            }

            // Interactive HSV Color Wheel
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .align(Alignment.CenterHorizontally)
                    .clip(CircleShape)
                    .pointerInput(bri) {
                        detectTapGestures { offset ->
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            val dx = offset.x - cx
                            val dy = offset.y - cy
                            val radius = (size.width * 0.5f).coerceAtLeast(1f)
                            val newSat = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
                            var newHue = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
                            if (newHue < 0f) newHue += 360f
                            hue = newHue
                            sat = newSat
                            val hex = ColorMath.hsbToHexRgba(HsbColor(hue, sat, bri))
                            hexInput = hex
                            onColorSelected(hex)
                        }
                    },
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val sweep = Brush.sweepGradient(
                        listOf(
                            Color.Red, Color.Yellow, Color.Green,
                            Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
                        ),
                    )
                    drawCircle(brush = sweep)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White, Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                            radius = size.minDimension * 0.5f,
                        ),
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(ColorMath.hexToArgbInt(activeColorHex)))
                        .border(1.5.dp, Color.White, CircleShape),
                )
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { next ->
                        hexInput = next
                        val clean = next.trim().removePrefix("#")
                        if ((clean.length == 6 || clean.length == 8) && clean.all { it in "0123456789abcdefABCDEF" }) {
                            val normalized = if (clean.length == 6) "#${clean.uppercase()}FF" else "#${clean.uppercase()}"
                            onColorSelected(normalized)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("HEX", fontSize = 10.sp) },
                )
            }

            Text("Luminozitate (B): ${(bri * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
            Slider(
                value = bri,
                onValueChange = {
                    bri = it
                    val hex = ColorMath.hsbToHexRgba(HsbColor(hue, sat, bri))
                    hexInput = hex
                    onColorSelected(hex)
                },
                valueRange = 0.05f..1f,
            )

            // Built-in Electric & Highlighter Palettes + Recent Colors
            ColorMath.DEFAULT_PALETTES.forEach { pal ->
                Text(pal.name, color = Color(0xFF94A3B8), fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pal.hexColors.forEach { hex ->
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(ColorMath.hexToArgbInt(hex)))
                                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                .clickable { onColorSelected(hex) },
                        )
                    }
                }
            }

            Text("Recente", color = Color(0xFF94A3B8), fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recentColors.take(8).forEach { hex ->
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(ColorMath.hexToArgbInt(hex)))
                            .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            .clickable { onColorSelected(hex) },
                    )
                }
            }

            // Color Harmony Pro (Complementary, Analogous, Triadic, Split-Complementary)
            Text("Color Harmony", color = ElectricViolet, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ColorHarmonyMode.entries.forEach { hm ->
                    FilterChip(
                        selected = harmonyMode == hm,
                        onClick = { harmonyMode = hm },
                        label = { Text(hm.labelRo, fontSize = 9.sp) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                harmonyColors.forEach { hex ->
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(ColorMath.hexToArgbInt(hex)))
                            .border(1.2.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                            .clickable { onColorSelected(hex) },
                    )
                }
            }
        }
    }
}
