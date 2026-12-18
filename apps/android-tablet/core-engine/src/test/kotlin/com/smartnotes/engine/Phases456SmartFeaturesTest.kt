package com.smartnotes.engine

import com.smartnotes.engine.ai.AiDeepLinkNavigator
import com.smartnotes.engine.ai.SpatialSourceRef
import com.smartnotes.engine.document.DocumentOverlayEngine
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.smart.AudioSyncController
import com.smartnotes.engine.smart.HandwrittenWordBlock
import com.smartnotes.engine.smart.LassoContentType
import com.smartnotes.engine.smart.PortalAndSmartTapeManager
import com.smartnotes.engine.smart.RecognizedShapeKind
import com.smartnotes.engine.smart.SemanticLassoClassifier
import com.smartnotes.engine.smart.ShapeSnapRecognizer
import com.smartnotes.engine.smart.VectorReflowEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class Phases456SmartFeaturesTest {

    @Test
    fun phase4NormalizedOverlayPageExplodeAndLiveExcerptsWork() {
        val (nx, ny) = DocumentOverlayEngine.pagePointToNormalized(297.64f, 420.945f, 595.28f, 841.89f)
        assertEquals(0.5f, nx, 1e-3f)
        assertEquals(0.5f, ny, 1e-3f)

        val exploded = DocumentOverlayEngine.explodePagesToCanvas(
            sourceAssetId = "asset_pdf_1",
            pageNumbers = listOf(1, 2, 3, 4),
            originX = 0f,
            originY = 0f,
            columns = 2,
        )
        assertEquals(4, exploded.size)
        assertTrue(exploded[1].worldBounds.minX > exploded[0].worldBounds.maxX)
        assertTrue(exploded[2].worldBounds.minY > exploded[0].worldBounds.maxY)

        val excerpt = DocumentOverlayEngine.createLiveExcerpt(
            sourceAssetId = "asset_pdf_1",
            sourcePageNumber = 2,
            normalizedCrop = BoundingBox(0.1f, 0.2f, 0.6f, 0.5f),
            targetX = 1200f,
            targetY = 300f,
        )
        assertEquals(2, excerpt.sourcePageNumber)
        assertEquals(0.1f, excerpt.normalizedSourceCrop.minX, 1e-4f)
    }

    @Test
    fun phase5ShapeSnapAndScribbleToEraseWorkAccurately() {
        // Straight line snap
        val linePts = (0..10).map { i ->
            StrokePoint(x = i * 20f, y = 100f + (if (i % 2 == 0) 1.5f else -1.5f), p = 0.5f, tilt = 0f, rot = 0f, dt = i * 8L)
        }
        val lineSnap = ShapeSnapRecognizer.recognizeAndSnap(linePts)
        assertEquals(RecognizedShapeKind.LINE, lineSnap?.kind)

        // Circle snap
        val circlePts = (0..36).map { i ->
            val a = (2.0 * PI * i) / 36.0
            StrokePoint(x = 200f + cos(a).toFloat() * 80f, y = 200f + sin(a).toFloat() * 80f, p = 0.6f, tilt = 0f, rot = 0f, dt = i * 8L)
        }
        val circleSnap = ShapeSnapRecognizer.recognizeAndSnap(circlePts)
        assertEquals(RecognizedShapeKind.CIRCLE, circleSnap?.kind)

        // Zig-zag scribble-to-erase
        val scribblePts = (0..12).map { i ->
            StrokePoint(x = if (i % 2 == 0) 50f else 150f, y = 50f + i * 4f, p = 0.7f, tilt = 0f, rot = 0f, dt = i * 10L)
        }
        assertTrue(ShapeSnapRecognizer.isScribbleToErase(scribblePts))
    }

    @Test
    fun phase5VectorReflowAudioSyncLassoPortalsAndSmartTapeWork() {
        // Vector Reflow wraps words exceeding maxLineWidth onto next line
        val words = listOf(
            HandwrittenWordBlock("w1", "Newton", listOf("s1"), BoundingBox(0f, 0f, 120f, 30f)),
            HandwrittenWordBlock("w2", "Second", listOf("s2"), BoundingBox(130f, 0f, 250f, 30f)),
            HandwrittenWordBlock("w3", "Law", listOf("s3"), BoundingBox(260f, 0f, 340f, 30f)),
        )
        val deltas = VectorReflowEngine.computeReflowDeltas(words, originX = 0f, originY = 0f, maxLineWidth = 260f)
        assertEquals(44f, deltas["w3"]?.second ?: 0f, 1e-3f) // wrapped to line 2
        assertEquals(1, VectorReflowEngine.searchHandwriting(words, "newton").size)

        // Audio Sync jumps directly to stroke's recorded audio offset
        val audio = AudioSyncController()
        audio.startRecording(nowEpochMs = 10_000L)
        val offset = audio.currentOffsetMs(nowEpochMs = 152_500L)
        assertEquals(142_500L, offset)
        val stroke = VectorStroke(
            strokeId = "str_audio_1",
            layerId = "lyr_main",
            tool = BrushTool.TECHNICAL_PEN,
            color = "#8B5CF6FF",
            baseWidth = 3f,
            createdAt = 152_500L,
            audioOffsetMs = offset,
            bbox = BoundingBox(0f, 0f, 10f, 10f),
            points = listOf(StrokePoint(0f, 0f, 0.5f, 0f, 0f, 0L)),
        )
        assertEquals(142_500L, audio.jumpToStroke(stroke))
        assertEquals(142_500L, audio.getPlaybackPositionMs())

        // Semantic Lasso classification
        assertEquals(LassoContentType.MATH_EQUATION, SemanticLassoClassifier.classify("F = m * a", 8).contentType)
        assertEquals(LassoContentType.DIAGRAM_OR_TABLE, SemanticLassoClassifier.classify("", 10, closedShapeCount = 3).contentType)
        assertEquals(LassoContentType.HANDWRITING_TEXT, SemanticLassoClassifier.classify("Meeting notes", 12).contentType)

        // Live Portals & Smart Tape study mode
        val mgr = PortalAndSmartTapeManager()
        val portal = mgr.addPortal("doc_src", BoundingBox(0f, 0f, 300f, 300f), BoundingBox(900f, 100f, 1200f, 400f))
        val updated = mgr.notifySourceEdited("doc_src", BoundingBox(50f, 50f, 120f, 120f))
        assertEquals(1, updated.size)
        assertEquals(portal.syncVersion + 1, updated.first().syncVersion)

        val tape = mgr.addSmartTape("lyr_tape", BoundingBox(10f, 10f, 110f, 50f))
        assertFalse(tape.revealed)
        val revealed = mgr.toggleSmartTapeAt(50f, 30f)
        assertNotNull(revealed)
        assertTrue(revealed!!.revealed)
    }

    @Test
    fun phase6SpatialDeepLinkNavigatorFramesExactCoordinates() {
        val cam = AiDeepLinkNavigator.computeCameraForCanvasDeepLink(
            ref = SpatialSourceRef.CanvasRegion(clusterId = "cls_04", x = 1420f, y = 860f, zoom = 1.4f),
            viewportWidthPx = 2880f,
            viewportHeightPx = 1800f,
        )
        val (screenX, screenY) = cam.worldToScreen(1420f, 860f)
        assertEquals(1440f, screenX, 1e-2f) // centered horizontally
        assertEquals(900f, screenY, 1e-2f)  // centered vertically

        val scrollY = AiDeepLinkNavigator.computeNotebookScrollOffsetPx(
            ref = SpatialSourceRef.NotebookPage(pageIndex = 3, yNorm = 0.42f),
            pageHeightPx = 1000f,
            pageGapPx = 20f,
        )
        assertEquals(3 * 1020f + 420f, scrollY, 1e-2f)
    }
}
