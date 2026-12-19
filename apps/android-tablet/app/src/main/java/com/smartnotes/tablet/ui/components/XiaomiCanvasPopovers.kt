package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.smartnotes.engine.brush.BrushPopoverFamily
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.ToolConfig
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.LineStyleType
import com.smartnotes.engine.model.PencilHardness
import com.smartnotes.tablet.ink.LiveBrushPreviewView
import com.smartnotes.tablet.ui.theme.ElectricViolet

/**
 * LEVEL 2 — Xiaomi Canvas Dedicated Per-Tool Popover:
 * - Top: 100% Real Live S-Curve Stroke Preview using ProStrokeRenderer (pressure 0.15 -> 1.0 -> 0.25 + tilt)
 * - Middle: ONLY the 2–4 specific parameters unique to this tool's BrushPopoverFamily (with exact numeric values)
 * - Bottom: Checkerboard Transparency -> Active Color Opacity Slider
 * - Footer: "📚 Schimbă Brush" (36-Brush Library) & "⚙ Brush Studio"
 */
@Composable
fun XiaomiToolSettingsPopover(
    config: ToolConfig,
    onUpdateConfig: (ToolConfig) -> Unit,
    onSelectEraserMode: (BrushTool) -> Unit,
    onOpenBrushLibrary: () -> Unit,
    onOpenBrushStudio: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val def = ProBrushEngine.definitionFor(config.tool)
    val params = config.params

    Surface(
        modifier = modifier
            .width(324.dp)
            .border(1.dp, XiaomiDockBorder, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF51C1E24),
        shadowElevation = 14.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Header: Tool Name + Engine badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(def.nameRo, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(def.renderEngine.labelRo, color = ElectricViolet, fontSize = 10.sp)
                }
                TextButton(onClick = onClose) { Text("×", color = Color(0xFF94A3B8), fontSize = 16.sp) }
            }

            // TOP: 100% Real Live S-Curve Preview backed by ProStrokeRenderer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp)),
            ) {
                AndroidView(
                    modifier = Modifier.matchParentSize(),
                    factory = { ctx -> LiveBrushPreviewView(ctx).apply { previewConfig = config } },
                    update = { view -> view.previewConfig = config },
                )
            }

            // MIDDLE: ONLY the 2–4 specific sliders unique to this BrushPopoverFamily!
            when (def.popoverFamily) {
                BrushPopoverFamily.BALLPOINT_GEL -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${"%.1f".format(config.thickness)}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Stabilizer",
                        valueText = "${(params.stabilizer * 100).toInt()}%",
                        value = params.stabilizer,
                        range = 0f..0.90f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(stabilizer = it))) },
                    )
                }

                BrushPopoverFamily.TECHNICAL_CAD -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${"%.1f".format(config.thickness)}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LineStyleType.entries.forEach { style ->
                            FilterChip(
                                selected = params.lineStyle == style,
                                onClick = { onUpdateConfig(config.copy(params = params.copy(lineStyle = style))) },
                                label = { Text(style.labelRo, fontSize = 10.sp) },
                            )
                        }
                    }
                    LabeledNumericSlider(
                        label = "Stabilizer",
                        valueText = "${(params.stabilizer * 100).toInt()}%",
                        value = params.stabilizer,
                        range = 0f..0.90f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(stabilizer = it))) },
                    )
                }

                BrushPopoverFamily.FOUNTAIN_CALLIGRAPHY -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Sensitivity",
                        valueText = "${(params.pressureSensitivity * 100).toInt()}%",
                        value = params.pressureSensitivity,
                        range = 0f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(pressureSensitivity = it))) },
                    )
                    LabeledNumericSlider(
                        label = "Tip size",
                        valueText = "${params.tipSize.toInt()}",
                        value = params.tipSize,
                        range = 1f..15f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(tipSize = it))) },
                    )
                }

                BrushPopoverFamily.GRAPHITE_PENCIL -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${"%.1f".format(config.thickness)}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Tilt sensitivity",
                        valueText = "${(params.tiltSensitivity * 100).toInt()}%",
                        value = params.tiltSensitivity,
                        range = 0f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(tiltSensitivity = it))) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Hardness", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PencilHardness.entries.forEach { h ->
                                FilterChip(
                                    selected = params.hardness == h,
                                    onClick = { onUpdateConfig(config.copy(params = params.copy(hardness = h, grain = h.grainBias))) },
                                    label = { Text(h.label, fontSize = 10.sp) },
                                )
                            }
                        }
                    }
                }

                BrushPopoverFamily.CHARCOAL_PASTEL -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Grain roughness",
                        valueText = "${(params.grain * 100).toInt()}%",
                        value = params.grain,
                        range = 0.1f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(grain = it))) },
                    )
                    LabeledNumericSlider(
                        label = "Tilt sensitivity",
                        valueText = "${(params.tiltSensitivity * 100).toInt()}%",
                        value = params.tiltSensitivity,
                        range = 0f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(tiltSensitivity = it))) },
                    )
                }

                BrushPopoverFamily.CHISEL_MARKER -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Tip angle",
                        valueText = "${params.tipAngleDeg.toInt()}°",
                        value = params.tipAngleDeg,
                        range = 0f..90f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(tipAngleDeg = it))) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Auto-straighten", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        Switch(
                            checked = params.autoStraighten,
                            onCheckedChange = { onUpdateConfig(config.copy(params = params.copy(autoStraighten = it))) },
                        )
                    }
                }

                BrushPopoverFamily.WATERCOLOR_WET -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Wetness / Pigment grain",
                        valueText = "${(params.wetness * 100).toInt()}%",
                        value = params.wetness,
                        range = 0.05f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(wetness = it, grain = it * 0.85f))) },
                    )
                    LabeledNumericSlider(
                        label = "Pressure sensitivity",
                        valueText = "${(params.pressureSensitivity * 100).toInt()}%",
                        value = params.pressureSensitivity,
                        range = 0f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(pressureSensitivity = it))) },
                    )
                }

                BrushPopoverFamily.AIRBRUSH_GLOW -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Softness / Feather",
                        valueText = "${(params.softness * 100).toInt()}%",
                        value = params.softness,
                        range = 0.1f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(softness = it))) },
                    )
                    LabeledNumericSlider(
                        label = "Flow",
                        valueText = "${(params.flow * 100).toInt()}%",
                        value = params.flow,
                        range = 0.05f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(flow = it))) },
                    )
                }

                BrushPopoverFamily.OIL_BRISTLE -> {
                    LabeledNumericSlider(
                        label = "Stroke thickness",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Bristle spread / Taper",
                        valueText = "${(params.taperEnd * 100).toInt()}%",
                        value = params.taperEnd,
                        range = 0f..0.95f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(taperEnd = it, taperStart = it * 0.7f))) },
                    )
                    LabeledNumericSlider(
                        label = "Color Mix / Load",
                        valueText = "${(params.colorMix * 100).toInt()}%",
                        value = params.colorMix,
                        range = 0f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(colorMix = it))) },
                    )
                }

                BrushPopoverFamily.SMUDGE_BLENDER -> {
                    LabeledNumericSlider(
                        label = "Brush size",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = def.minThickness..def.maxThickness,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    LabeledNumericSlider(
                        label = "Strength",
                        valueText = "${(params.colorMix * 100).toInt()}%",
                        value = params.colorMix,
                        range = 0.1f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(colorMix = it))) },
                    )
                    LabeledNumericSlider(
                        label = "Softness",
                        valueText = "${(params.softness * 100).toInt()}%",
                        value = params.softness,
                        range = 0.1f..1f,
                        onChange = { onUpdateConfig(config.copy(params = params.copy(softness = it))) },
                    )
                }

                BrushPopoverFamily.ERASER -> {
                    LabeledNumericSlider(
                        label = "Eraser size",
                        valueText = "${config.thickness.toInt()}",
                        value = config.thickness,
                        range = 4f..80f,
                        onChange = { onUpdateConfig(config.copy(thickness = it)) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            BrushTool.ERASER_PARTIAL to "Precizie",
                            BrushTool.ERASER_STROKE to "Stroke",
                            BrushTool.KNEADED_ERASER to "Kneaded",
                        ).forEach { (eTool, lbl) ->
                            FilterChip(
                                selected = config.tool == eTool,
                                onClick = { onSelectEraserMode(eTool) },
                                label = { Text(lbl, fontSize = 10.sp) },
                            )
                        }
                    }
                    if (config.tool == BrushTool.ERASER_PARTIAL || config.tool == BrushTool.KNEADED_ERASER) {
                        LabeledNumericSlider(
                            label = "Softness",
                            valueText = "${(params.softness * 100).toInt()}%",
                            value = params.softness,
                            range = 0f..1f,
                            onChange = { onUpdateConfig(config.copy(params = params.copy(softness = it))) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Erase highlighter only", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        Switch(
                            checked = params.eraseHighlighterOnly,
                            onCheckedChange = { onUpdateConfig(config.copy(params = params.copy(eraseHighlighterOnly = it))) },
                        )
                    }
                }
            }

            // BOTTOM: Opacity Slider with Checkerboard Transparency -> Active Tool Color Gradient!
            if (def.popoverFamily != BrushPopoverFamily.ERASER) {
                CheckerboardOpacitySlider(
                    opacity = params.opacity,
                    activeColor = Color(ColorMath.hexToArgbInt(config.colorHex)),
                    onOpacityChange = { onUpdateConfig(config.copy(params = params.copy(opacity = it))) },
                )
            }

            // COMPACT FOOTER: 2 discreet buttons (36-Brush Library & Brush Studio)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onOpenBrushLibrary) {
                    Text("📚 Schimbă Brush", color = ElectricViolet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onOpenBrushStudio) {
                    Text("⚙ Brush Studio", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun LabeledNumericSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Color(0xFFCBD5E1), fontSize = 11.sp)
            Text(valueText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.height(28.dp),
        )
    }
}

/**
 * Xiaomi Canvas signature Opacity Slider:
 * Checkerboard transparency grid on the left fading smoothly into the tool's active color on the right,
 * with a crisp white-bordered circular thumb.
 */
@Composable
fun CheckerboardOpacitySlider(
    opacity: Float,
    activeColor: Color,
    onOpacityChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Opacity", color = Color(0xFFCBD5E1), fontSize = 11.sp)
            Text("${(opacity * 100).toInt()}%", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val next = (offset.x / size.width.toFloat()).coerceIn(0.05f, 1f)
                        onOpacityChange(next)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val next = (change.position.x / size.width.toFloat()).coerceIn(0.05f, 1f)
                        onOpacityChange(next)
                    }
                },
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val cell = 6.dp.toPx()
                val cols = (size.width / cell).toInt() + 1
                val rows = (size.height / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val isLight = (r + c) % 2 == 0
                        drawRect(
                            color = if (isLight) Color(0xFF525866) else Color(0xFF2B2F3A),
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
                // Gradient from transparent to active tool color
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(activeColor.copy(alpha = 0f), activeColor.copy(alpha = 1f)),
                    ),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.22f),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
                val thumbX = (opacity.coerceIn(0.05f, 1f) * size.width)
                    .coerceIn(10.dp.toPx(), size.width - 10.dp.toPx())
                drawCircle(
                    color = activeColor.copy(alpha = opacity.coerceIn(0.1f, 1f)),
                    radius = 9.dp.toPx(),
                    center = Offset(thumbX, size.height * 0.5f),
                )
                drawCircle(
                    color = Color.White,
                    radius = 9.dp.toPx(),
                    center = Offset(thumbX, size.height * 0.5f),
                    style = Stroke(width = 2.2.dp.toPx()),
                )
            }
        }
    }
}
