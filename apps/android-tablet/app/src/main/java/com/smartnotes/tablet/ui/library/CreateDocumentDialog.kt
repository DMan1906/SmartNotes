package com.smartnotes.tablet.ui.library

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.window.Dialog
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.PageOrientation
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.notebook.PageSizePreset
import com.smartnotes.tablet.R
import com.smartnotes.tablet.ui.theme.ElectricViolet

private val COVER_COLORS = listOf(
    "#8B5CF6FF",
    "#38BDF8FF",
    "#34D399FF",
    "#F59E0BFF",
    "#F43F5EFF",
    "#64748BFF",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateDocumentDialog(
    initialFolderId: String?,
    onDismiss: () -> Unit,
    onCreate: (NewDocumentSpec) -> Unit,
    onLaunchImportPicker: () -> Unit,
) {
    var selectedMode by remember { mutableStateOf(DocumentMode.NOTEBOOK) }
    var title by remember { mutableStateOf("") }
    var pagePreset by remember { mutableStateOf(PageSizePreset.A4) }
    var orientation by remember { mutableStateOf(PageOrientation.PORTRAIT) }
    var template by remember { mutableStateOf(PageTemplate.DOTTED) }
    var coverColor by remember { mutableStateOf(COVER_COLORS.first()) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp)),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF161822),
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "${stringResource(R.string.new_document)} — Smart Notes",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                // Explicit workspace type selector: Notebook | Sketch | Drawing
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        DocumentMode.NOTEBOOK to stringResource(R.string.mode_notebook),
                        DocumentMode.SKETCH to stringResource(R.string.mode_sketch),
                        DocumentMode.DRAWING to stringResource(R.string.mode_drawing),
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(label, fontSize = 12.sp) },
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Titlu / Title") },
                    placeholder = {
                        Text(
                            when (selectedMode) {
                                DocumentMode.NOTEBOOK -> "Caiet nou"
                                DocumentMode.SKETCH -> "Schiță infinită"
                                DocumentMode.DRAWING -> "Desen nou"
                            },
                        )
                    },
                )

                if (selectedMode == DocumentMode.NOTEBOOK) {
                    Text("Format & Orientare / Page Size", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PageSizePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = pagePreset == preset,
                                onClick = { pagePreset = preset },
                                label = { Text(preset.name, fontSize = 11.sp) },
                            )
                        }
                        FilterChip(
                            selected = orientation == PageOrientation.PORTRAIT,
                            onClick = { orientation = PageOrientation.PORTRAIT },
                            label = { Text("Portrait", fontSize = 11.sp) },
                        )
                        FilterChip(
                            selected = orientation == PageOrientation.LANDSCAPE,
                            onClick = { orientation = PageOrientation.LANDSCAPE },
                            label = { Text("Landscape", fontSize = 11.sp) },
                        )
                    }

                    Text("Șablon pagină / Template", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            PageTemplate.BLANK to "Alb",
                            PageTemplate.LINED to "Linii",
                            PageTemplate.GRID to "Pătrățele",
                            PageTemplate.DOTTED to "Puncte",
                            PageTemplate.CORNELL to "Cornell",
                            PageTemplate.MUSIC to "Muzical",
                        ).forEach { (tpl, label) ->
                            FilterChip(
                                selected = template == tpl,
                                onClick = { template = tpl },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }

                    Text("Copertă / Cover Color", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        COVER_COLORS.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(ColorMath.hexToArgbInt(hex)))
                                    .border(
                                        width = if (coverColor == hex) 2.5.dp else 1.dp,
                                        color = if (coverColor == hex) Color.White else Color.White.copy(alpha = 0.25f),
                                        shape = CircleShape,
                                    )
                                    .clickable { coverColor = hex },
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (selectedMode == DocumentMode.SKETCH) {
                            "Endless Canvas infinit optimizat pentru diagrame, notițe tehnice, grile dinamice și Scene."
                        } else {
                            "Endless Canvas infinit optimizat pentru ilustrație, layere avansate și brush-uri artistice."
                        },
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                    )
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onLaunchImportPicker()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("📄 ${stringResource(R.string.import_document)}", color = Color.White, fontSize = 12.sp)
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Anulează") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val finalTitle = title.trim().ifEmpty {
                                when (selectedMode) {
                                    DocumentMode.NOTEBOOK -> "Caiet nou"
                                    DocumentMode.SKETCH -> "Schiță nouă"
                                    DocumentMode.DRAWING -> "Desen nou"
                                }
                            }
                            onCreate(
                                NewDocumentSpec(
                                    title = finalTitle,
                                    mode = selectedMode,
                                    pageSizePreset = pagePreset,
                                    orientation = orientation,
                                    template = template,
                                    coverColorHex = coverColor,
                                    folderId = initialFolderId,
                                ),
                            )
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    ) {
                        Text("Creează")
                    }
                }
            }
        }
    }
}
