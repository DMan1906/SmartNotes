package com.smartnotes.tablet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.notebook.NotebookPage
import com.smartnotes.tablet.R
import com.smartnotes.tablet.ui.theme.ElectricViolet
import com.smartnotes.tablet.ui.theme.GlassSurfaceDark

/**
 * Notebook Mode Sidebar: multi-page thumbnails/list, + Add Page with template selection,
 * duplicate/delete page, and live non-destructive Margin Expansion (+0%..+60% left/right).
 */
@Composable
fun NotebookSidebar(
    pages: List<NotebookPage>,
    activePageIndex: Int,
    onSelectPage: (Int) -> Unit,
    onAddPage: (PageTemplate) -> Unit,
    onChangePageTemplate: (Int, PageTemplate) -> Unit,
    onDeletePage: (Int) -> Unit,
    onMarginExpansionChange: (leftRatio: Float, rightRatio: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePage = pages.getOrNull(activePageIndex)

    Surface(
        modifier = modifier
            .width(260.dp)
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = GlassSurfaceDark,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${stringResource(R.string.pages_sidebar)} (${pages.size})",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                TextButton(onClick = { onAddPage(activePage?.template ?: PageTemplate.DOTTED) }) {
                    Text(stringResource(R.string.add_page), color = ElectricViolet, fontSize = 12.sp)
                }
            }

            LazyColumn(
                modifier = Modifier.height(210.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(pages, key = { it.id }) { page ->
                    val selected = page.pageIndex == activePageIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) ElectricViolet.copy(alpha = 0.25f)
                                else Color.White.copy(alpha = 0.05f),
                            )
                            .border(
                                1.dp,
                                if (selected) ElectricViolet else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { onSelectPage(page.pageIndex) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Pag. ${page.pageIndex + 1}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(
                                text = page.template.name.lowercase(),
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                            )
                        }
                        if (pages.size > 1) {
                            Text(
                                text = "×",
                                color = Color(0xFFF87171),
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .clickable { onDeletePage(page.pageIndex) }
                                    .padding(4.dp),
                            )
                        }
                    }
                }
            }

            if (activePage != null) {
                Text("Șablon pagină activă", color = Color(0xFF94A3B8), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        PageTemplate.BLANK to "Alb",
                        PageTemplate.LINED to "Linii",
                        PageTemplate.GRID to "Grilă",
                        PageTemplate.DOTTED to "Puncte",
                    ).forEach { (tpl, lbl) ->
                        FilterChip(
                            selected = activePage.template == tpl,
                            onClick = { onChangePageTemplate(activePage.pageIndex, tpl) },
                            label = { Text(lbl, fontSize = 10.sp) },
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${stringResource(R.string.margin_expansion)} (Dreapta): +${(activePage.marginRightRatio * 100).toInt()}%",
                    color = Color.LightGray,
                    fontSize = 11.sp,
                )
                Slider(
                    value = activePage.marginRightRatio,
                    onValueChange = { onMarginExpansionChange(activePage.marginLeftRatio, it) },
                    valueRange = 0f..0.60f,
                )

                Text(
                    text = "${stringResource(R.string.margin_expansion)} (Stânga): +${(activePage.marginLeftRatio * 100).toInt()}%",
                    color = Color.LightGray,
                    fontSize = 11.sp,
                )
                Slider(
                    value = activePage.marginLeftRatio,
                    onValueChange = { onMarginExpansionChange(it, activePage.marginRightRatio) },
                    valueRange = 0f..0.60f,
                )
            }
        }
    }
}
