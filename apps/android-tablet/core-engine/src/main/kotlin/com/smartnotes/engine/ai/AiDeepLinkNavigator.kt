package com.smartnotes.engine.ai

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.CameraViewport
import java.util.UUID

sealed interface SpatialSourceRef {
    data class CanvasRegion(
        val clusterId: String,
        val x: Float,
        val y: Float,
        val zoom: Float,
    ) : SpatialSourceRef

    data class NotebookPage(
        val pageIndex: Int,
        val yNorm: Float,
    ) : SpatialSourceRef
}

/**
 * First-class interactive AI Note card pinned directly onto the 'AI Notes' layer
 * with full support for selection, drag-move, corner/edge resize, collapse/expand,
 * text editing, Undo/Redo, Eraser, Lasso, and Room DB persistence.
 */
data class PinnedAiNoteCard(
    val cardId: String = "ai_${UUID.randomUUID().toString().take(8)}",
    val layerId: String = "lyr_ai_notes",
    val pageIndex: Int = 0,
    val mode: String, // intuitive | step_by_step | audit_fix
    val title: String,
    val markdownBody: String,
    val anchorX: Float,
    val anchorY: Float,
    val cardX: Float,
    val cardY: Float,
    val width: Float = 300f,
    val height: Float = 156f,
    val scale: Float = 1.0f,
    val isCollapsed: Boolean = false,
    val sourceRef: SpatialSourceRef = SpatialSourceRef.CanvasRegion("cls_pin", cardX, cardY, 1f),
) {
    companion object {
        const val MIN_WIDTH = 170f
        const val MAX_WIDTH = 720f
        const val MIN_HEIGHT = 84f
        const val MAX_HEIGHT = 760f
        const val COLLAPSED_WIDTH = 168f
        const val COLLAPSED_HEIGHT = 40f
    }

    fun effectiveWidth(): Float = if (isCollapsed) COLLAPSED_WIDTH else (width * scale).coerceIn(MIN_WIDTH, MAX_WIDTH)
    fun effectiveHeight(): Float = if (isCollapsed) COLLAPSED_HEIGHT else (height * scale).coerceIn(MIN_HEIGHT, MAX_HEIGHT)

    fun worldBoundingBox(): BoundingBox = BoundingBox(
        minX = cardX,
        minY = cardY,
        maxX = cardX + effectiveWidth(),
        maxY = cardY + effectiveHeight(),
    )

    /**
     * Clamps this card's size and position strictly inside [pageBounds] (used in NOTEBOOK mode).
     */
    fun clampedInside(pageBounds: BoundingBox): PinnedAiNoteCard {
        val availW = (pageBounds.width - 12f).coerceAtLeast(100f)
        val availH = (pageBounds.height - 12f).coerceAtLeast(60f)
        val clampedW = if (isCollapsed) width else width.coerceIn(MIN_WIDTH.coerceAtMost(availW), availW)
        val clampedH = if (isCollapsed) height else height.coerceIn(MIN_HEIGHT.coerceAtMost(availH), availH)
        val effW = if (isCollapsed) COLLAPSED_WIDTH.coerceAtMost(availW) else (clampedW * scale).coerceAtMost(availW)
        val effH = if (isCollapsed) COLLAPSED_HEIGHT.coerceAtMost(availH) else (clampedH * scale).coerceAtMost(availH)
        val maxX = (pageBounds.maxX - effW - 4f).coerceAtLeast(pageBounds.minX + 4f)
        val maxY = (pageBounds.maxY - effH - 4f).coerceAtLeast(pageBounds.minY + 4f)
        return copy(
            width = clampedW,
            height = clampedH,
            cardX = cardX.coerceIn(pageBounds.minX + 4f, maxX),
            cardY = cardY.coerceIn(pageBounds.minY + 4f, maxY),
            anchorX = anchorX.coerceIn(pageBounds.minX + 4f, pageBounds.maxX - 4f),
            anchorY = anchorY.coerceIn(pageBounds.minY + 4f, pageBounds.maxY - 4f),
        )
    }
}

/**
 * Resolves AI Summarize Spatial Deep-Links into exact smooth-zoom camera viewports
 * or notebook page scroll offsets.
 */
object AiDeepLinkNavigator {

    fun computeCameraForCanvasDeepLink(
        ref: SpatialSourceRef.CanvasRegion,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ): CameraViewport {
        val targetZoom = ref.zoom.coerceIn(0.25f, 5.0f)
        val offsetX = viewportWidthPx * 0.5f - ref.x * targetZoom
        val offsetY = viewportHeightPx * 0.5f - ref.y * targetZoom
        return CameraViewport(offsetX = offsetX, offsetY = offsetY, zoom = targetZoom)
    }

    fun computeNotebookScrollOffsetPx(
        ref: SpatialSourceRef.NotebookPage,
        pageHeightPx: Float,
        pageGapPx: Float = 24f,
    ): Float = ref.pageIndex * (pageHeightPx + pageGapPx) + ref.yNorm.coerceIn(0f, 1f) * pageHeightPx
}
