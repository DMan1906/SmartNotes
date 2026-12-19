package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.smartnotes.engine.ai.PinnedAiNoteCard
import com.smartnotes.engine.ai.SpatialSourceRef
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.smart.SmartTapeBlock
import com.smartnotes.tablet.ink.CanvasPerfMetrics
import com.smartnotes.tablet.math.InkModelDownloadState
import com.smartnotes.tablet.ui.AppUpdateUiState
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark
import kotlin.math.roundToInt

/**
 * Fix 1: Discreet Performance HUD (FPS / Frame ms / Draw Calls) toggleable from Settings.
 */
@Composable
fun PerformanceHudBadge(
    metrics: CanvasPerfMetrics,
    modifier: Modifier = Modifier,
) {
    val accent = when {
        metrics.frameMs <= 8.5f -> Color(0xFF34D399)
        metrics.frameMs <= 16.5f -> Color(0xFFFBBF24)
        else -> Color(0xFFF87171)
    }
    Surface(
        modifier = modifier.border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(10.dp)),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xE60D0E12),
    ) {
        Text(
            text = "FPS: ${metrics.fps} • ${"%.1f".format(metrics.frameMs)} ms • Draws: ${metrics.drawCalls}",
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/**
 * Fix 5: Transient 1-second HUD pill shown during Focus Pen Pro barrel swipes / button toggles.
 */
@Composable
fun TransientGestureHudPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.border(1.5.dp, ElectricViolet, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF0161822),
    ) {
        Text(
            text = "✒️ $text",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/**
 * Fix 2: Floating Action Bar above selected MathResultObject bounding box:
 * [A-] [A+] [Editează] [Culoare] [Duplică] [🗑] [×]
 */
@Composable
fun MathLabelTransformBar(
    screenX: Float,
    screenY: Float,
    minTopPx: Int = 12,
    onDecreaseFont: () -> Unit,
    onIncreaseFont: () -> Unit,
    onEdit: () -> Unit,
    onRecolor: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .offset { IntOffset(screenX.roundToInt().coerceAtLeast(12), (screenY - 64f).roundToInt().coerceAtLeast(minTopPx)) }
            .border(1.5.dp, ElectricViolet, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xF2161822),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(onClick = onDecreaseFont) { Text("A-", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            TextButton(onClick = onIncreaseFont) { Text("A+", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            TextButton(onClick = onEdit) { Text("Editează", color = ElectricViolet, fontSize = 11.sp) }
            TextButton(onClick = onRecolor) { Text("Culoare", color = Color.White, fontSize = 11.sp) }
            TextButton(onClick = onDuplicate) { Text("Duplică", color = Color.White, fontSize = 11.sp) }
            TextButton(onClick = onDelete) { Text("🗑", color = Color(0xFFF87171), fontSize = 13.sp) }
            TextButton(onClick = onDismiss) { Text("×", color = Color.LightGray, fontSize = 13.sp) }
        }
    }
}

/**
 * Bug 5: Floating Action Bar directly above a selected AI Explain card:
 * [Editează] [Micșorează / Extinde] [Copiază] [Șterge] [×]
 */
@Composable
fun AiCardTransformBar(
    screenX: Float,
    screenY: Float,
    isCollapsed: Boolean,
    minTopPx: Int = 12,
    onEdit: () -> Unit,
    onToggleCollapse: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .offset { IntOffset(screenX.roundToInt().coerceAtLeast(12), (screenY - 64f).roundToInt().coerceAtLeast(minTopPx)) }
            .border(1.5.dp, ElectricViolet, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xF2161822),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(onClick = onEdit) { Text("Editează", color = ElectricViolet, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = onToggleCollapse) {
                Text(if (isCollapsed) "Extinde" else "Micșorează", color = Color.White, fontSize = 11.sp)
            }
            TextButton(onClick = onCopy) { Text("Copiază", color = Color.White, fontSize = 11.sp) }
            TextButton(onClick = onDelete) { Text("🗑 Șterge", color = Color(0xFFF87171), fontSize = 11.sp) }
            TextButton(onClick = onDismiss) { Text("×", color = Color.LightGray, fontSize = 13.sp) }
        }
    }
}

@Composable
fun EditAiCardDialog(
    card: PinnedAiNoteCard,
    onSave: (title: String, markdown: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var titleInput by remember(card.cardId) { mutableStateOf(card.title) }
    var bodyInput by remember(card.cardId) { mutableStateOf(card.markdownBody) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, ElectricViolet.copy(alpha = 0.5f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Editează card AI Explain", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Titlu") },
                )
                OutlinedTextField(
                    value = bodyInput,
                    onValueChange = { bodyInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    label = { Text("Text explicație") },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Anulează") }
                    Button(
                        onClick = { onSave(titleInput, bodyInput) },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    ) { Text("Salvează") }
                }
            }
        }
    }
}

/**
 * Discreet badge shown while ML Kit Digital Ink offline model is downloading so OCR never fails silently.
 */
@Composable
fun OcrModelDownloadingBadge(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xEB161822),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "⏳ Se descarcă modelul Math OCR offline...",
                color = Color(0xFF38BDF8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Clean modal dialog for inserting or editing a Text Box on canvas.
 */
@Composable
fun InsertTextBoxDialog(
    initialText: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var textInput by remember(initialText) { mutableStateOf(initialText) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, ElectricViolet.copy(alpha = 0.5f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Inserează Text pe Canvas", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    label = { Text("Text") },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Anulează") }
                    Button(
                        onClick = {
                            val clean = textInput.trim()
                            if (clean.isNotEmpty()) onConfirm(clean)
                            onDismiss()
                        },
                        enabled = textInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    ) { Text("Inserează") }
                }
            }
        }
    }
}

/**
 * Bug 3 Mode 1: Floating Auto-Detected '=' Math Result Chip shown right next to handwritten '='.
 */
data class FloatingMathSuggestion(
    val recognizedExpression: String,
    val computedAnswer: String?,
    val isPlotCandidate: Boolean = false,
    val worldAnchorX: Float,
    val worldAnchorY: Float,
    val equationBounds: BoundingBox? = null,
    val errorHint: String? = null,
)

@Composable
fun FloatingMathResultChip(
    suggestion: FloatingMathSuggestion,
    screenX: Float,
    screenY: Float,
    minTopPx: Int = 16,
    onInsertOnCanvas: () -> Unit,
    onOpenPlotOrEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .offset { IntOffset(screenX.roundToInt().coerceAtLeast(16), (screenY - 56f).roundToInt().coerceAtLeast(minTopPx)) }
            .border(1.5.dp, ElectricViolet, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xF2161822),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (suggestion.computedAnswer != null) {
                Text(
                    text = "= ${suggestion.computedAnswer}",
                    color = Color(0xFF34D399),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
                Button(
                    onClick = onInsertOnCanvas,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                ) {
                    Text("✓ Inserează", fontSize = 11.sp)
                }
                if (suggestion.isPlotCandidate) {
                    TextButton(onClick = onOpenPlotOrEdit) { Text("📈 Plot", color = Color.White, fontSize = 11.sp) }
                } else {
                    TextButton(onClick = onOpenPlotOrEdit) { Text("✎", color = Color.LightGray, fontSize = 12.sp) }
                }
            } else {
                Text(
                    text = suggestion.errorHint ?: "Nu am recunoscut ecuația — apasă pentru a edita manual",
                    color = Color(0xFFFBBF24),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onOpenPlotOrEdit() },
                )
            }
            TextButton(onClick = onDismiss) { Text("✕", color = Color.LightGray, fontSize = 12.sp) }
        }
    }
}

/**
 * Bug 2: Smart Tape Secondary Bar (shown when Smart Tape tool is active on Notebook)
 * + Long-Press Floating Menu (Dezvăluie / Ascunde / Șterge banda).
 */
@Composable
fun SmartTapeSecondaryBar(
    tapeCount: Int,
    allRevealed: Boolean,
    onToggleRevealAll: () -> Unit,
    onDeleteAllOnPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.border(1.dp, ElectricViolet.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = GlassSurfaceDark,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Bandă ($tapeCount)", color = ElectricViolet, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onToggleRevealAll) {
                Text(if (allRevealed) "Acoperă toate" else "Dezvăluie toate", color = Color.White, fontSize = 11.sp)
            }
            TextButton(onClick = onDeleteAllOnPage) {
                Text("Șterge toate benzile de pe pagină", color = Color(0xFFF87171), fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun SmartTapeContextMenu(
    tape: SmartTapeBlock,
    screenX: Float,
    screenY: Float,
    minTopPx: Int = 16,
    onToggleReveal: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .offset { IntOffset(screenX.roundToInt().coerceAtLeast(16), (screenY - 64f).roundToInt().coerceAtLeast(minTopPx)) }
            .border(1.dp, ElectricViolet, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xF2161822),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onToggleReveal(); onDismiss() }) {
                Text(if (tape.revealed) "Ascunde" else "Dezvăluie", color = Color.White, fontSize = 12.sp)
            }
            TextButton(onClick = { onDelete(); onDismiss() }) {
                Text("Șterge banda", color = Color(0xFFF87171), fontSize = 12.sp)
            }
            TextButton(onClick = onDismiss) { Text("×", color = Color.LightGray) }
        }
    }
}

/**
 * Semantic Lasso Floating Contextual Action Bar shown whenever strokes are selected.
 */
@Composable
fun SemanticLassoActionBar(
    selectedCount: Int,
    supportsMath: Boolean,
    onDuplicate: () -> Unit,
    onRecolor: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onDelete: () -> Unit,
    onExplain: () -> Unit,
    onCalculateMath: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selectedCount <= 0) return
    Surface(
        modifier = modifier.border(1.dp, ElectricViolet.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = GlassSurfaceDark,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Lasso ($selectedCount)", color = ElectricViolet, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            if (supportsMath) {
                TextButton(onClick = onCalculateMath) { Text("Math (=)", fontSize = 11.sp, color = Color(0xFF34D399)) }
            }
            TextButton(onClick = onExplain) { Text("✨ AI", fontSize = 11.sp, color = Color.White) }
            TextButton(onClick = onRecolor) { Text("🎨 Culoare", fontSize = 11.sp, color = Color.White) }
            TextButton(onClick = onDuplicate) { Text("⧉ Duplică", fontSize = 11.sp, color = Color.White) }
            TextButton(onClick = onFlipHorizontal) { Text("⇆ H", fontSize = 11.sp, color = Color.White) }
            TextButton(onClick = onFlipVertical) { Text("⇅ V", fontSize = 11.sp, color = Color.White) }
            TextButton(onClick = onDelete) { Text("🗑", fontSize = 12.sp, color = Color(0xFFF87171)) }
            TextButton(onClick = onClearSelection) { Text("×", color = Color.LightGray) }
        }
    }
}

/**
 * Bug 3 Mode 2: 100% Offline Math Notes Dialog (Shunting-Yard AST + Variables + Units + Native Pan/Zoom 2D Plot)
 * with explicit "Încercuiește ecuația" (Lasso OCR) and "Introdu / Verifică expresia" + Insert onto Canvas!
 */
@Composable
fun MathNotesPlotDialog(
    initialExpression: String,
    ocrModelState: InkModelDownloadState,
    onStartMathLasso: () -> Unit,
    onInsertResultOnCanvas: (resultText: String, sourceExpr: String, sourceEndsWithEquals: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var exprInput by remember(initialExpression) {
        mutableStateOf(
            initialExpression.ifBlank { "x = 12\ny = 3\nx * y + 5 =\n120 mm + 4.5 inch =\ny = x^2 - 4" },
        )
    }
    var plotCenterX by remember { mutableDoubleStateOf(0.0) }
    var plotCenterY by remember { mutableDoubleStateOf(0.0) }
    var plotSpanX by remember { mutableDoubleStateOf(12.0) }

    val evaluation = remember(exprInput, plotCenterX, plotSpanX) {
        OfflineMathEvaluator.evaluateScript(
            rawText = exprInput,
            xMin = plotCenterX - plotSpanX * 0.5,
            xMax = plotCenterX + plotSpanX * 0.5,
            plotSamples = 141,
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, ElectricViolet.copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Math Notes (fx) — 100% Offline", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = when (ocrModelState) {
                            InkModelDownloadState.DOWNLOADING -> "OCR: Se descarcă..."
                            InkModelDownloadState.READY -> "OCR: Activ offline"
                            else -> "Evaluator local"
                        },
                        color = Color(0xFF34D399),
                        fontSize = 10.sp,
                    )
                }

                // Mode 2 Option 1: Circle handwritten equation on page
                Button(
                    onClick = {
                        onDismiss()
                        onStartMathLasso()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF252838)),
                ) {
                    Text("◯ Încercuiește ecuația de pe pagină (OCR + Calcul)", color = Color.White, fontSize = 12.sp)
                }

                // Mode 2 Option 2: Type / verify / edit equation with live offline AST evaluation
                OutlinedTextField(
                    value = exprInput,
                    onValueChange = { exprInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    label = { Text("Introdu sau verifică expresia (ex: 15 + 27 = sau y = x^2 - 4)") },
                )

                // Live Results box
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0D0E12))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (evaluation.lineResults.isEmpty()) {
                        Text("Scrie o expresie pentru calcul instant.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    } else {
                        evaluation.lineResults.forEach { res ->
                            Text(
                                text = "${res.input}  →  ${res.formattedResult}",
                                color = if (res.isError) Color(0xFFF87171) else Color(0xFF34D399),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                // Interactive Pan/Zoom Native 2D Plot when y = f(x) is present
                evaluation.latestPlot?.let { plot ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Plot 2D: y = ${plot.expression}", color = ElectricViolet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row {
                            TextButton(onClick = { plotSpanX = (plotSpanX * 1.4).coerceAtMost(80.0) }) { Text("−", color = Color.White) }
                            TextButton(onClick = { plotCenterX = 0.0; plotCenterY = 0.0; plotSpanX = 12.0 }) { Text("Reset", color = ElectricViolet, fontSize = 11.sp) }
                            TextButton(onClick = { plotSpanX = (plotSpanX * 0.7).coerceAtLeast(2.0) }) { Text("+", color = Color.White) }
                        }
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(185.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0D0E12))
                            .pointerInput(plotSpanX) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val unitsPerPx = plotSpanX / size.width.coerceAtLeast(1)
                                    plotCenterX -= dragAmount.x * unitsPerPx
                                    plotCenterY += dragAmount.y * unitsPerPx
                                }
                            },
                    ) {
                        val spanY = plotSpanX * (size.height / size.width.coerceAtLeast(1f))
                        val xMin = plotCenterX - plotSpanX * 0.5
                        val yMax = plotCenterY + spanY * 0.5
                        fun toScreenX(wx: Double) = (((wx - xMin) / plotSpanX) * size.width).toFloat()
                        fun toScreenY(wy: Double) = (((yMax - wy) / spanY) * size.height).toFloat()

                        // Axes
                        val axisX = toScreenX(0.0)
                        val axisY = toScreenY(0.0)
                        if (axisY in 0f..size.height) {
                            drawLine(Color(0x6694A3B8), Offset(0f, axisY), Offset(size.width, axisY), strokeWidth = 1.5f)
                        }
                        if (axisX in 0f..size.width) {
                            drawLine(Color(0x6694A3B8), Offset(axisX, 0f), Offset(axisX, size.height), strokeWidth = 1.5f)
                        }

                        val path = Path()
                        var started = false
                        for (pt in plot.samples) {
                            val sx = toScreenX(pt.x)
                            val sy = toScreenY(pt.y)
                            if (sy in -size.height..size.height * 2f) {
                                if (!started) { path.moveTo(sx, sy); started = true } else path.lineTo(sx, sy)
                            } else {
                                started = false
                            }
                        }
                        drawPath(path, color = ElectricViolet, style = Stroke(width = 3.5f))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    evaluation.latestDisplayAnswer?.let { answer ->
                        Button(
                            onClick = {
                                val lastLine = exprInput.lines().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
                                onInsertResultOnCanvas(answer, exprInput, lastLine.endsWith("="))
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        ) { Text("✓ Inserează pe canvas") }
                    }
                    TextButton(onClick = onDismiss) { Text("Închide") }
                }
            }
        }
    }
}

/**
 * AI Explain & AI Summarize Assistant Sheet with Pin to Canvas ('AI Notes' layer) & Spatial Deep-Links.
 */
@Composable
fun AiAssistantDialog(
    documentTitle: String,
    strokeCount: Int,
    pinnedCards: List<PinnedAiNoteCard>,
    onPinExplainCard: (mode: String, title: String, markdown: String) -> Unit,
    onJumpToDeepLink: (SpatialSourceRef) -> Unit,
    onDismiss: () -> Unit,
) {
    var activeTab by remember { mutableStateOf("explain") }
    var explainMode by remember { mutableStateOf("intuitive") }
    var promptContext by remember { mutableStateOf("") }
    var generatedResult by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, ElectricViolet.copy(alpha = 0.5f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = activeTab == "explain", onClick = { activeTab = "explain" }, label = { Text("✨ AI Explain") })
                    FilterChip(selected = activeTab == "summarize", onClick = { activeTab = "summarize" }, label = { Text("📋 AI Summarize") })
                }

                if (activeTab == "explain") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("intuitive" to "Intuitiv", "step_by_step" to "Pas cu pas", "audit_fix" to "Audit & Fix").forEach { (id, lbl) ->
                            FilterChip(selected = explainMode == id, onClick = { explainMode = id }, label = { Text(lbl, fontSize = 11.sp) })
                        }
                    }

                    OutlinedTextField(
                        value = promptContext,
                        onValueChange = { promptContext = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Text / Formulă selectată (opțional)") },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val modeTitle = when (explainMode) {
                                    "step_by_step" -> "Explicație pas cu pas"
                                    "audit_fix" -> "Audit & Corectură"
                                    else -> "Explicație intuitivă"
                                }
                                generatedResult = "$modeTitle pentru \"$documentTitle\" (${promptContext.ifBlank { "$strokeCount trăsături" }}):\n" +
                                    "• Mod local_fallback (configurează LLM_PROVIDER în .env / Settings pentru Gemini/OpenAI/Ollama)."
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        ) { Text("Generează") }

                        if (generatedResult.isNotBlank()) {
                            Button(onClick = { onPinExplainCard(explainMode, "AI Explain ($explainMode)", generatedResult); onDismiss() }) {
                                Text("📌 Inserează pe canvas")
                            }
                        }
                    }

                    if (generatedResult.isNotBlank()) {
                        Text(
                            text = generatedResult,
                            color = Color.White,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0D0E12))
                                .padding(10.dp),
                        )
                    }
                } else {
                    Text("Rezumat structurat cu Spatial Deep-Links ($strokeCount trăsături)", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    listOf(
                        Triple("Idee principală: Structură notițe în $documentTitle", SpatialSourceRef.CanvasRegion("cls_01", 0f, 0f, 1.3f), "Zoom → Centru"),
                        Triple("Action Item: Verifică formulele și conexiunile", SpatialSourceRef.CanvasRegion("cls_02", 320f, 180f, 1.6f), "Zoom → Regiune 2"),
                    ).forEach { (text, ref, cta) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0D0E12))
                                .clickable { onJumpToDeepLink(ref); onDismiss() }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(cta, color = ElectricViolet, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (pinnedCards.isNotEmpty()) {
                        Text("Carduri ancorate pe AI Notes: ${pinnedCards.size}", color = Color(0xFF34D399), fontSize = 11.sp)
                    }
                }

                Button(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Închide") }
            }
        }
    }
}

/**
 * Automatic GitHub Releases Update Dialog (shown automatically when a newer release exists on DMan1906/SmartNotes).
 */
@Composable
fun AppUpdateDialog(
    updateState: AppUpdateUiState,
    onInstallOrDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val update = updateState.availableUpdate
    if (update == null && updateState.installErrorTitle == null) return
    val sizeMb = if ((update?.apkSizeBytes ?: 0L) > 0L) {
        " (${"%.1f".format((update?.apkSizeBytes ?: 0L) / (1024f * 1024f))} MB)"
    } else ""

    Dialog(onDismissRequest = { if (!updateState.isDownloading && !updateState.isInstalling) onDismiss() }) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.5.dp, ElectricViolet.copy(alpha = 0.6f), RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(
                        painter = painterResource(id = com.smartnotes.tablet.R.drawable.ic_brand_logo),
                        contentDescription = "Smart Notes Logo",
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp)),
                    )
                    Text(
                        text = if (update != null) {
                            "Actualizare Smart Notes v${update.latestVersion}"
                        } else {
                            updateState.installErrorTitle ?: "Actualizare Smart Notes"
                        },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (update != null) {
                    Text(
                        text = "Versiune instalată: v${update.currentVersion} → Nouă: v${update.latestVersion}$sizeMb",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (update != null && update.changelog.isNotBlank()) {
                    Text(
                        text = update.changelog,
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0D0E12))
                            .padding(10.dp),
                    )
                }

                if (updateState.installErrorTitle != null && updateState.installErrorDetail != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x33EF4444))
                            .border(1.dp, Color(0xFFEF4444), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "⚠ ${updateState.installErrorTitle}",
                            color = Color(0xFFFCA5A5),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = updateState.installErrorDetail,
                            color = Color(0xFFFEE2E2),
                            fontSize = 11.sp,
                        )
                    }
                }

                Text(
                    text = updateState.statusMessage,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                )

                if (updateState.isDownloading) {
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = ElectricViolet,
                    )
                } else if (updateState.isInstalling) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF34D399),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !updateState.isDownloading && !updateState.isInstalling,
                    ) { Text("Închide") }
                    if (update != null || updateState.downloadedApkPath != null) {
                        Button(
                            onClick = onInstallOrDownload,
                            enabled = !updateState.isDownloading && !updateState.isInstalling,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                        ) {
                            Text(
                                text = when {
                                    updateState.isDownloading -> "Se descarcă..."
                                    updateState.isInstalling -> "Se instalează..."
                                    updateState.downloadedApkPath != null -> "Instalează APK"
                                    else -> "Actualizează acum"
                                },
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
