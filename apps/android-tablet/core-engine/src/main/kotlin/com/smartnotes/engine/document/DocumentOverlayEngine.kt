package com.smartnotes.engine.document

import com.smartnotes.engine.model.BoundingBox
import java.util.UUID

/**
 * A page placed onto the Endless Canvas via Page Explode so the user can visually
 * connect concepts across multiple pages of an imported PDF/DOCX.
 */
data class ExplodedPageTile(
    val tileId: String,
    val sourceAssetId: String,
    val pageNumber: Int, // 1-based
    val worldBounds: BoundingBox,
)

/**
 * Live Excerpt cropped from a document page and placed on an Endless Canvas
 * with an interactive backlink to the exact source page & normalized region.
 */
data class LiveDocumentExcerpt(
    val excerptId: String,
    val sourceAssetId: String,
    val sourcePageNumber: Int,
    val normalizedSourceCrop: BoundingBox, // [0.0..1.0]
    val canvasPlacement: BoundingBox,
)

/**
 * Manages normalized [0.0, 1.0] document overlay coordinates (guaranteeing identical alignment
 * across Xiaomi Pad 8 Pro, Phone Companion, Desktop Mirror, and PDF export),
 * Page Explode, and Live Excerpts.
 */
object DocumentOverlayEngine {

    fun pagePointToNormalized(
        pageX: Float,
        pageY: Float,
        pageWidth: Float,
        pageHeight: Float,
    ): Pair<Float, Float> {
        val safeW = pageWidth.coerceAtLeast(1f)
        val safeH = pageHeight.coerceAtLeast(1f)
        return (pageX / safeW).coerceIn(0f, 1f) to (pageY / safeH).coerceIn(0f, 1f)
    }

    fun normalizedToPagePoint(
        normX: Float,
        normY: Float,
        pageWidth: Float,
        pageHeight: Float,
    ): Pair<Float, Float> = (normX * pageWidth) to (normY * pageHeight)

    /**
     * Explodes selected document pages side-by-side onto the Endless Canvas.
     */
    fun explodePagesToCanvas(
        sourceAssetId: String,
        pageNumbers: List<Int>,
        originX: Float,
        originY: Float,
        pageWidthWorld: Float = 595.28f,
        pageHeightWorld: Float = 841.89f,
        gapWorld: Float = 64f,
        columns: Int = 3,
    ): List<ExplodedPageTile> {
        val safeCols = columns.coerceAtLeast(1)
        return pageNumbers.mapIndexed { idx, pageNum ->
            val col = idx % safeCols
            val row = idx / safeCols
            val x = originX + col * (pageWidthWorld + gapWorld)
            val y = originY + row * (pageHeightWorld + gapWorld)
            ExplodedPageTile(
                tileId = "tile_${UUID.randomUUID().toString().take(8)}",
                sourceAssetId = sourceAssetId,
                pageNumber = pageNum,
                worldBounds = BoundingBox(x, y, x + pageWidthWorld, y + pageHeightWorld),
            )
        }
    }

    fun createLiveExcerpt(
        sourceAssetId: String,
        sourcePageNumber: Int,
        normalizedCrop: BoundingBox,
        targetX: Float,
        targetY: Float,
        targetWidth: Float = 360f,
    ): LiveDocumentExcerpt {
        val clamped = BoundingBox(
            minX = normalizedCrop.minX.coerceIn(0f, 1f),
            minY = normalizedCrop.minY.coerceIn(0f, 1f),
            maxX = normalizedCrop.maxX.coerceIn(0f, 1f),
            maxY = normalizedCrop.maxY.coerceIn(0f, 1f),
        )
        val aspect = (clamped.height / clamped.width.coerceAtLeast(0.01f)).coerceIn(0.2f, 4f)
        val targetHeight = targetWidth * aspect
        return LiveDocumentExcerpt(
            excerptId = "exc_${UUID.randomUUID().toString().take(8)}",
            sourceAssetId = sourceAssetId,
            sourcePageNumber = sourcePageNumber,
            normalizedSourceCrop = clamped,
            canvasPlacement = BoundingBox(targetX, targetY, targetX + targetWidth, targetY + targetHeight),
        )
    }
}
