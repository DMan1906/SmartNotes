package com.smartnotes.engine.smart

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.VectorStroke
import java.util.UUID

/**
 * Handwritten word cluster linking parametric strokes to recognized text for instant
 * cross-notebook search and automatic Vector Reflow when inserting/deleting words mid-line.
 */
data class HandwrittenWordBlock(
    val wordId: String,
    val text: String,
    val strokeIds: List<String>,
    val bbox: BoundingBox,
)

object VectorReflowEngine {
    /**
     * Reflows a sequence of handwritten word blocks into wrapped lines within [maxLineWidth],
     * returning the `(dx, dy)` translation delta for every word so strokes shift smoothly
     * when words are inserted or deleted mid-paragraph.
     */
    fun computeReflowDeltas(
        words: List<HandwrittenWordBlock>,
        originX: Float,
        originY: Float,
        maxLineWidth: Float,
        wordSpacing: Float = 14f,
        lineHeight: Float = 44f,
    ): Map<String, Pair<Float, Float>> {
        val deltas = LinkedHashMap<String, Pair<Float, Float>>()
        var cursorX = originX
        var cursorY = originY

        for (w in words) {
            val wordW = w.bbox.width.coerceAtLeast(8f)
            if (cursorX > originX && (cursorX - originX + wordW) > maxLineWidth) {
                cursorX = originX
                cursorY += lineHeight
            }
            val dx = cursorX - w.bbox.minX
            val dy = cursorY - w.bbox.minY
            deltas[w.wordId] = dx to dy
            cursorX += wordW + wordSpacing
        }
        return deltas
    }

    fun searchHandwriting(
        words: List<HandwrittenWordBlock>,
        query: String,
    ): List<HandwrittenWordBlock> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return words.filter { it.text.lowercase().contains(q) }
    }
}

/**
 * Audio Sync anchored directly to stroke timestamps:
 * tapping any handwritten word or formula jumps playback to the exact recorded millisecond.
 */
data class AudioChapter(val title: String, val startMs: Long, val summary: String)

class AudioSyncController {
    private var recordingStartEpochMs: Long? = null
    private var playbackPositionMs: Long = 0L
    private val chapters = mutableListOf<AudioChapter>()

    fun startRecording(nowEpochMs: Long) {
        recordingStartEpochMs = nowEpochMs
    }

    fun stopRecording() {
        recordingStartEpochMs = null
    }

    fun currentOffsetMs(nowEpochMs: Long): Long? =
        recordingStartEpochMs?.let { (nowEpochMs - it).coerceAtLeast(0L) }

    fun jumpToStroke(stroke: VectorStroke): Long? {
        val offset = stroke.audioOffsetMs ?: return null
        playbackPositionMs = offset
        return playbackPositionMs
    }

    fun getPlaybackPositionMs(): Long = playbackPositionMs

    fun addChapter(chapter: AudioChapter) {
        chapters += chapter
        chapters.sortBy { it.startMs }
    }

    fun getChapters(): List<AudioChapter> = chapters.toList()
}

/**
 * Semantic Lasso contextual classifier (Handwriting vs Equation vs Diagram/Table).
 */
enum class LassoContentType {
    HANDWRITING_TEXT,
    MATH_EQUATION,
    DIAGRAM_OR_TABLE,
}

data class SemanticLassoMenu(
    val contentType: LassoContentType,
    val actions: List<String>,
)

object SemanticLassoClassifier {
    private val MATH_PATTERN = Regex("[=+\\-*/^]|\\b(sin|cos|tan|sqrt|int|sum|kg|mm|inch)\\b")

    fun classify(ocrText: String, strokeCount: Int, closedShapeCount: Int = 0): SemanticLassoMenu {
        val clean = ocrText.trim()
        return when {
            closedShapeCount >= 2 || (clean.isEmpty() && strokeCount >= 6) -> SemanticLassoMenu(
                contentType = LassoContentType.DIAGRAM_OR_TABLE,
                actions = listOf("diagram_to_clean", "extract_table_csv", "ai_explain"),
            )
            MATH_PATTERN.containsMatchIn(clean) -> SemanticLassoMenu(
                contentType = LassoContentType.MATH_EQUATION,
                actions = listOf("solve_step_by_step", "convert_latex", "plot_2d", "ai_explain"),
            )
            else -> SemanticLassoMenu(
                contentType = LassoContentType.HANDWRITING_TEXT,
                actions = listOf("ai_explain", "ai_summarize", "proofread", "translate", "convert_markdown"),
            )
        }
    }
}

/**
 * Live Portals (synced canvas/notebook regions) & Smart Tape (study reveal/hide mode).
 */
data class LivePortal(
    val portalId: String = "prt_${UUID.randomUUID().toString().take(8)}",
    val sourceDocumentId: String,
    val sourceRegion: BoundingBox,
    val targetPlacement: BoundingBox,
    val syncVersion: Long = 1L,
)

data class SmartTapeBlock(
    val tapeId: String = "tap_${UUID.randomUUID().toString().take(8)}",
    val documentId: String = "",
    val pageIndex: Int = 0,
    val layerId: String,
    val bbox: BoundingBox,
    val revealed: Boolean = false,
)

class PortalAndSmartTapeManager {
    private val portals = mutableListOf<LivePortal>()
    private val tapes = mutableListOf<SmartTapeBlock>()

    fun addPortal(sourceDocumentId: String, sourceRegion: BoundingBox, targetPlacement: BoundingBox): LivePortal {
        val p = LivePortal(
            sourceDocumentId = sourceDocumentId,
            sourceRegion = sourceRegion,
            targetPlacement = targetPlacement,
        )
        portals += p
        return p
    }

    /**
     * Called when [editedBounds] in [sourceDocumentId] changes; bumps syncVersion on all intersecting portals.
     */
    fun notifySourceEdited(sourceDocumentId: String, editedBounds: BoundingBox): List<LivePortal> {
        val updated = mutableListOf<LivePortal>()
        for (i in portals.indices) {
            val p = portals[i]
            if (p.sourceDocumentId == sourceDocumentId && p.sourceRegion.intersects(editedBounds)) {
                val bumped = p.copy(syncVersion = p.syncVersion + 1)
                portals[i] = bumped
                updated += bumped
            }
        }
        return updated
    }

    fun addSmartTape(layerId: String, bbox: BoundingBox): SmartTapeBlock {
        val t = SmartTapeBlock(layerId = layerId, bbox = bbox, revealed = false)
        tapes += t
        return t
    }

    fun toggleSmartTapeAt(x: Float, y: Float): SmartTapeBlock? {
        val idx = tapes.indexOfFirst { it.bbox.contains(x, y) }
        if (idx < 0) return null
        val toggled = tapes[idx].copy(revealed = !tapes[idx].revealed)
        tapes[idx] = toggled
        return toggled
    }
}
