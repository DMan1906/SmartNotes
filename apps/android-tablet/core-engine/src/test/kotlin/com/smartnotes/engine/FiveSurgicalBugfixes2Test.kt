package com.smartnotes.engine

import com.smartnotes.engine.ai.PinnedAiNoteCard
import com.smartnotes.engine.math.EqualsSignDetector
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.notebook.NotebookPage
import com.smartnotes.engine.notebook.NotebookPageLayout
import com.smartnotes.engine.notebook.PageSizePreset
import com.smartnotes.engine.stylus.FocusPenInputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveSurgicalBugfixes2Test {

    @Test
    fun bug1HardwareKeyControllerNeverConsumesStandardKeyboardKeys() {
        val controller = FocusPenInputController()
        // Android KEYCODE_DEL = 67, KEYCODE_FORWARD_DEL = 112, KEYCODE_ENTER = 66, KEYCODE_A = 29
        assertTrue(controller.onHardwareKeyEvent(67, 1000L).isEmpty())
        assertTrue(controller.onHardwareKeyEvent(112, 1010L).isEmpty())
        assertTrue(controller.onHardwareKeyEvent(66, 1020L).isEmpty())
        assertTrue(controller.onHardwareKeyEvent(29, 1030L).isEmpty())
        // Stylus primary button (311) must still work
        assertTrue(controller.onHardwareKeyEvent(FocusPenInputController.KEYCODE_STYLUS_BUTTON_PRIMARY, 1040L).isNotEmpty())
    }

    @Test
    fun bug3NotebookPageLayoutEnforcesBoundsAndIncludesMarginExpansion() {
        val page0 = NotebookPage(
            pageIndex = 0,
            widthPt = PageSizePreset.A4.widthPt,
            heightPt = PageSizePreset.A4.heightPt,
            marginLeftRatio = 0f,
            marginRightRatio = 0.25f,
        )
        val pages = listOf(page0)
        val bounds = NotebookPageLayout.pageBounds(pages, 0)!!
        val expectedWidth = PageSizePreset.A4.widthPt * 1.25f
        assertEquals(expectedWidth, bounds.width, 1e-2f)
        assertEquals(PageSizePreset.A4.heightPt, bounds.height, 1e-2f)

        // Inside expanded margin -> accepted
        assertNotNull(NotebookPageLayout.findPageContaining(pages, bounds.maxX - 10f, bounds.minY + 20f))
        // Outside left/right/top/bottom of page -> strictly rejected
        assertNull(NotebookPageLayout.findPageContaining(pages, bounds.minX - 5f, bounds.centerY))
        assertNull(NotebookPageLayout.findPageContaining(pages, bounds.maxX + 5f, bounds.centerY))
        assertNull(NotebookPageLayout.findPageContaining(pages, bounds.centerX, bounds.minY - 5f))
        assertNull(NotebookPageLayout.findPageContaining(pages, bounds.centerX, bounds.maxY + 5f))

        // Dragging outside page strictly clamps to edge
        val (cx, cy) = NotebookPageLayout.clampPointToBounds(bounds.maxX + 120f, bounds.minY - 50f, bounds)
        assertEquals(bounds.maxX, cx, 1e-4f)
        assertEquals(bounds.minY, cy, 1e-4f)
    }

    @Test
    fun bug4MathNotesRejectsLettersAndWordsAndNeverDuplicatesEquals() {
        // Single letters & ordinary words MUST be 100% ignored
        listOf("e", "f", "t", "E", "F", "e =", "f =", "el", "for", "test", "hello =", "x", "y").forEach { word ->
            assertFalse("Expected '$word' to be rejected", OfflineMathEvaluator.isValidAutoMathExpression(word))
        }

        // Valid math expressions & functions MUST be accepted
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("12 + 8 ="))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("15 * 3"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("sqrt(16) + 4 ="))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("y = x^2 - 4"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("f(x) = 2x + 1"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("100 °C -> °F"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("x + y =", knownVariables = setOf("x", "y")))

        // Never duplicate '=' when user already wrote '=' on canvas
        assertEquals("20", OfflineMathEvaluator.formatInsertionText("20", sourceEndsWithEquals = true))
        assertEquals("20", OfflineMathEvaluator.formatInsertionText("= 20", sourceEndsWithEquals = true))
        // Include '=' only when calculated from Lasso selection without '='
        assertEquals("= 20", OfflineMathEvaluator.formatInsertionText("20", sourceEndsWithEquals = false))
    }

    @Test
    fun bug4EqualsSignDetectorRejectsLetterFAndCurvedLetterE() {
        fun makeStroke(id: String, pts: List<Pair<Float, Float>>, ts: Long = 1000L): VectorStroke {
            val sp = pts.mapIndexed { idx, (x, y) -> StrokePoint(x, y, 0.6f, 0f, 0f, idx * 8L) }
            return VectorStroke(
                strokeId = id,
                layerId = "lyr_main",
                tool = BrushTool.FOUNTAIN_PEN,
                color = "#FFFFFFFF",
                baseWidth = 3f,
                createdAt = ts,
                bbox = BoundingBox.fromPoints(sp),
                points = sp,
            )
        }

        // Letter 'F': vertical stem + two horizontal bars touching it -> MUST NOT trigger '='!
        val verticalStem = makeStroke("stem", listOf(100f to 80f, 100f to 140f), ts = 1000L)
        val topBar = makeStroke("bar1", listOf(100f to 84f, 136f to 85f), ts = 1100L)
        val midBar = makeStroke("bar2", listOf(100f to 106f, 132f to 107f), ts = 1200L)
        assertNull(EqualsSignDetector.detectFromRecentStrokes(listOf(verticalStem, topBar, midBar)))

        // Curved arcs (like top/bottom of 'e') -> low straightness -> MUST NOT trigger '='!
        val curved1 = makeStroke(
            "c1",
            listOf(100f to 100f, 110f to 90f, 120f to 92f, 130f to 100f, 118f to 104f),
            ts = 1000L,
        )
        val curved2 = makeStroke(
            "c2",
            listOf(100f to 114f, 112f to 122f, 124f to 120f, 132f to 114f, 115f to 112f),
            ts = 1100L,
        )
        assertNull(EqualsSignDetector.detectFromRecentStrokes(listOf(curved1, curved2)))

        // Genuine handwritten '=' with 2 separate parallel horizontal bars -> MUST detect!
        val eq1 = makeStroke("eq1", listOf(220f to 100f, 258f to 101f), ts = 2000L)
        val eq2 = makeStroke("eq2", listOf(222f to 114f, 256f to 115f), ts = 2150L)
        val detected = EqualsSignDetector.detectFromRecentStrokes(listOf(eq1, eq2))
        assertNotNull(detected)
        assertEquals(setOf("eq1", "eq2"), detected!!.equalsStrokeIds)
    }

    @Test
    fun bug5AiNoteCardSupportsCollapseBoundsAndNotebookPageClamping() {
        val card = PinnedAiNoteCard(
            mode = "intuitive",
            title = "Explicație",
            markdownBody = "Text de test",
            anchorX = 50f,
            anchorY = 60f,
            cardX = 400f,
            cardY = 100f,
            width = 320f,
            height = 180f,
        )
        val expandedBox = card.worldBoundingBox()
        assertEquals(320f, expandedBox.width, 1e-2f)
        assertEquals(180f, expandedBox.height, 1e-2f)

        val collapsedBox = card.copy(isCollapsed = true).worldBoundingBox()
        assertEquals(PinnedAiNoteCard.COLLAPSED_WIDTH, collapsedBox.width, 1e-2f)
        assertEquals(PinnedAiNoteCard.COLLAPSED_HEIGHT, collapsedBox.height, 1e-2f)

        val pageBounds = BoundingBox(-297f, 40f, 297f, 881f)
        val clamped = card.clampedInside(pageBounds)
        val clampedBox = clamped.worldBoundingBox()
        assertTrue(clampedBox.minX >= pageBounds.minX)
        assertTrue(clampedBox.maxX <= pageBounds.maxX)
        assertTrue(clampedBox.minY >= pageBounds.minY)
        assertTrue(clampedBox.maxY <= pageBounds.maxY)
    }
}
