package com.smartnotes.engine.notebook

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.PageTemplate
import java.util.UUID

enum class PageSizePreset(val widthPt: Float, val heightPt: Float) {
    A4(595.28f, 841.89f),
    A5(419.53f, 595.28f),
    LETTER(612.0f, 792.0f),
}

data class NotebookPage(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val widthPt: Float = PageSizePreset.A4.widthPt,
    val heightPt: Float = PageSizePreset.A4.heightPt,
    val template: PageTemplate = PageTemplate.DOTTED,
    val marginLeftRatio: Float = 0f,  // 0.0 .. 0.60 non-destructive expansion
    val marginRightRatio: Float = 0f, // 0.0 .. 0.60 non-destructive expansion
    val sourceAssetId: String? = null,
    val sourcePageNumber: Int? = null,
) {
    val totalEffectiveWidthPt: Float
        get() = widthPt * (1f + marginLeftRatio + marginRightRatio)

    /**
     * Converts a normalized X coordinate on the original base page [0..1] to the expanded page coordinate.
     */
    fun baseNormalizedXToExpandedX(normX: Float): Float =
        widthPt * marginLeftRatio + (normX * widthPt)

    /**
     * Converts an expanded page X coordinate back to normalized original-page space
     * (negative values = left expanded margin; >1.0 = right expanded margin).
     */
    fun expandedXToBaseNormalizedX(expandedX: Float): Float =
        (expandedX - widthPt * marginLeftRatio) / widthPt
}

/**
 * Manages unlimited multi-page Notebooks, page templates, interleaving blank/grid pages
 * between imported PDF/DOCX pages, and non-destructive Margin Expansion (+20%..+60%).
 */
class NotebookPageManager(
    initialPages: List<NotebookPage> = listOf(NotebookPage(pageIndex = 0)),
) {
    private val pages = initialPages.sortedBy { it.pageIndex }.toMutableList()

    fun getPages(): List<NotebookPage> = pages.toList()

    fun getPage(index: Int): NotebookPage? = pages.getOrNull(index)

    fun appendPage(
        preset: PageSizePreset = PageSizePreset.A4,
        template: PageTemplate = PageTemplate.DOTTED,
    ): NotebookPage = insertPageAt(pages.size, preset.widthPt, preset.heightPt, template)

    fun insertPageAt(
        index: Int,
        widthPt: Float = PageSizePreset.A4.widthPt,
        heightPt: Float = PageSizePreset.A4.heightPt,
        template: PageTemplate = PageTemplate.GRID,
        sourceAssetId: String? = null,
        sourcePageNumber: Int? = null,
    ): NotebookPage {
        val safeIndex = index.coerceIn(0, pages.size)
        val created = NotebookPage(
            pageIndex = safeIndex,
            widthPt = widthPt,
            heightPt = heightPt,
            template = template,
            sourceAssetId = sourceAssetId,
            sourcePageNumber = sourcePageNumber,
        )
        pages.add(safeIndex, created)
        reindex()
        return pages[safeIndex]
    }

    fun setTemplate(pageIndex: Int, template: PageTemplate): Boolean {
        if (pageIndex !in pages.indices) return false
        pages[pageIndex] = pages[pageIndex].copy(template = template)
        return true
    }

    /**
     * Non-destructively expands left or right margin by [ratio] (clamped to 0.0..0.60, e.g. +20%..+60%).
     */
    fun setMarginExpansion(
        pageIndex: Int,
        leftRatio: Float = pages.getOrNull(pageIndex)?.marginLeftRatio ?: 0f,
        rightRatio: Float = pages.getOrNull(pageIndex)?.marginRightRatio ?: 0f,
    ): NotebookPage? {
        if (pageIndex !in pages.indices) return null
        val updated = pages[pageIndex].copy(
            marginLeftRatio = leftRatio.coerceIn(0f, 0.60f),
            marginRightRatio = rightRatio.coerceIn(0f, 0.60f),
        )
        pages[pageIndex] = updated
        return updated
    }

    fun removePage(pageIndex: Int): Boolean {
        if (pages.size <= 1 || pageIndex !in pages.indices) return false
        pages.removeAt(pageIndex)
        reindex()
        return true
    }

    private fun reindex() {
        for (i in pages.indices) {
            pages[i] = pages[i].copy(pageIndex = i)
        }
    }
}

/**
 * Single source of truth for Notebook world-space page rectangles (including active Margin Expansion).
 * Used identically by input validation, rendering clipRect, and object clamping in NOTEBOOK mode.
 */
object NotebookPageLayout {
    const val TOP_OFFSET_Y = 40f
    const val PAGE_GAP_Y = 48f

    fun allPageBounds(pages: List<NotebookPage>): List<Pair<NotebookPage, BoundingBox>> {
        if (pages.isEmpty()) return emptyList()
        val result = ArrayList<Pair<NotebookPage, BoundingBox>>(pages.size)
        var cursorY = TOP_OFFSET_Y
        for (page in pages) {
            val leftExpand = page.widthPt * page.marginLeftRatio
            val rightExpand = page.widthPt * page.marginRightRatio
            val totalW = page.widthPt + leftExpand + rightExpand
            val x0 = -totalW * 0.5f
            val y0 = cursorY
            result += page to BoundingBox(
                minX = x0,
                minY = y0,
                maxX = x0 + totalW,
                maxY = y0 + page.heightPt,
            )
            cursorY += page.heightPt + PAGE_GAP_Y
        }
        return result
    }

    fun pageBounds(pages: List<NotebookPage>, pageIndex: Int): BoundingBox? =
        allPageBounds(pages).firstOrNull { it.first.pageIndex == pageIndex }?.second

    fun findPageContaining(pages: List<NotebookPage>, wx: Float, wy: Float): Pair<NotebookPage, BoundingBox>? =
        allPageBounds(pages).firstOrNull { (_, bounds) -> bounds.contains(wx, wy) }

    fun clampPointToBounds(wx: Float, wy: Float, bounds: BoundingBox): Pair<Float, Float> =
        wx.coerceIn(bounds.minX, bounds.maxX) to wy.coerceIn(bounds.minY, bounds.maxY)

    /**
     * Computes guaranteed safe placement bounds inside [pageBounds] for ANY inserted object in NOTEBOOK mode
     * (MathResultObject, CanvasAiNoteItem, TextBox, Plot2D) from Auto-Detect, fx button, or Lasso.
     *
     * Smart placement order when [equationBounds] is supplied:
     * 1. Right of equation: x = eqBounds.maxX + gap, y = eqBounds.centerY - h/2
     * 2. If overflows right margin -> immediately below equation: x = eqBounds.minX, y = eqBounds.maxY + gap
     * 3. If overflows bottom margin -> above equation: x = eqBounds.minX, y = eqBounds.minY - h - gap
     * 4. Final absolute clamping inside [pageBounds] inset by [padding].
     */
    fun computeSafePlacementBounds(
        preferredRect: BoundingBox,
        pageBounds: BoundingBox,
        padding: Float = 16f,
        equationBounds: BoundingBox? = null,
        gap: Float = 12f,
    ): BoundingBox {
        val safePadX = padding.coerceAtMost(pageBounds.width * 0.25f)
        val safePadY = padding.coerceAtMost(pageBounds.height * 0.25f)
        val maxAllowedWidth = (pageBounds.width - 2f * safePadX).coerceAtLeast(24f)
        val maxAllowedHeight = (pageBounds.height - 2f * safePadY).coerceAtLeast(20f)
        val finalWidth = preferredRect.width.coerceAtLeast(24f).coerceAtMost(maxAllowedWidth)
        val finalHeight = preferredRect.height.coerceAtLeast(20f).coerceAtMost(maxAllowedHeight)

        var x: Float
        var y: Float
        if (equationBounds != null) {
            // 1. Try immediately to the right of the equation
            x = equationBounds.maxX + gap
            y = equationBounds.centerY - finalHeight * 0.5f

            // 2. If it overflows the right margin -> move immediately below the equation
            if (x + finalWidth > pageBounds.maxX - safePadX) {
                x = equationBounds.minX
                y = equationBounds.maxY + gap

                // 3. If it overflows the bottom margin -> move above the equation
                if (y + finalHeight > pageBounds.maxY - safePadY) {
                    y = equationBounds.minY - finalHeight - gap
                }
            }
        } else {
            x = preferredRect.minX
            y = preferredRect.minY
        }

        // 4. Final absolute clamp strictly inside pageBounds with padding
        val minX = pageBounds.minX + safePadX
        val maxX = (pageBounds.maxX - finalWidth - safePadX).coerceAtLeast(minX)
        val minY = pageBounds.minY + safePadY
        val maxY = (pageBounds.maxY - finalHeight - safePadY).coerceAtLeast(minY)
        val finalX = x.coerceIn(minX, maxX)
        val finalY = y.coerceIn(minY, maxY)
        return BoundingBox(
            minX = finalX,
            minY = finalY,
            maxX = finalX + finalWidth,
            maxY = finalY + finalHeight,
        )
    }

    fun isStrictlyInsidePage(rect: BoundingBox, pageBounds: BoundingBox, tolerance: Float = 2f): Boolean =
        rect.minX >= pageBounds.minX - tolerance &&
            rect.maxX <= pageBounds.maxX + tolerance &&
            rect.minY >= pageBounds.minY - tolerance &&
            rect.maxY <= pageBounds.maxY + tolerance
}
