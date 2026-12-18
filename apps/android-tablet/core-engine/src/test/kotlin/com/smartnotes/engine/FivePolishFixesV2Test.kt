package com.smartnotes.engine

import com.smartnotes.engine.brush.StrokeArcLengthResampler
import com.smartnotes.engine.math.EqualsSignDetector
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.notebook.NotebookPage
import com.smartnotes.engine.notebook.NotebookPageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class FivePolishFixesV2Test {

    private fun makeStroke(id: String, pts: List<Pair<Float, Float>>, createdAt: Long = 1000L): VectorStroke {
        val sPts = pts.mapIndexed { i, (x, y) -> StrokePoint(x, y, 0.7f, 0.1f, 0f, i * 10L) }
        return VectorStroke(
            strokeId = id,
            layerId = "lyr_1",
            tool = BrushTool.BALLPOINT_PEN,
            color = "#FFFFFFFF",
            baseWidth = 3f,
            createdAt = createdAt,
            bbox = BoundingBox.fromPoints(sPts),
            points = sPts,
            pageIndex = 0,
        )
    }

    @Test
    fun `computeSafePlacementBounds places right when room exists and moves below near right A4 margin`() {
        val page = NotebookPage(pageIndex = 0)
        val pageBounds = NotebookPageLayout.pageBounds(listOf(page), 0)!!

        // Case 1: Equation near left side -> result stays cleanly to the right
        val eqLeft = BoundingBox(pageBounds.minX + 40f, pageBounds.minY + 100f, pageBounds.minX + 180f, pageBounds.minY + 140f)
        val pref = BoundingBox(0f, 0f, 110f, 38f)
        val placedRight = NotebookPageLayout.computeSafePlacementBounds(pref, pageBounds, padding = 16f, equationBounds = eqLeft, gap = 12f)
        assertTrue("Should place right of equation when space exists", placedRight.minX >= eqLeft.maxX + 10f)
        assertTrue(NotebookPageLayout.isStrictlyInsidePage(placedRight, pageBounds))

        // Case 2: Equation written right against right margin ("14 + 26 =") -> wraps BELOW equation inside page!
        val eqNearRight = BoundingBox(pageBounds.maxX - 140f, pageBounds.minY + 120f, pageBounds.maxX - 18f, pageBounds.minY + 160f)
        val placedBelow = NotebookPageLayout.computeSafePlacementBounds(pref, pageBounds, padding = 16f, equationBounds = eqNearRight, gap = 12f)
        assertTrue("Should move immediately below equation when right edge overflows", placedBelow.minY >= eqNearRight.maxY + 10f)
        assertTrue("Must never overflow right margin", placedBelow.maxX <= pageBounds.maxX - 15.9f)
        assertTrue(NotebookPageLayout.isStrictlyInsidePage(placedBelow, pageBounds))

        // Case 3: Equation in bottom-right corner -> wraps ABOVE equation strictly inside page!
        val eqBottomRight = BoundingBox(pageBounds.maxX - 140f, pageBounds.maxY - 60f, pageBounds.maxX - 18f, pageBounds.maxY - 20f)
        val placedAbove = NotebookPageLayout.computeSafePlacementBounds(pref, pageBounds, padding = 16f, equationBounds = eqBottomRight, gap = 12f)
        assertTrue("Should move above equation when bottom edge overflows", placedAbove.maxY <= eqBottomRight.minY - 10f)
        assertTrue(NotebookPageLayout.isStrictlyInsidePage(placedAbove, pageBounds))

        // Case 4: Huge object wider than page -> clamped strictly within page width - 2*padding
        val oversized = BoundingBox(pageBounds.maxX + 200f, pageBounds.maxY + 200f, pageBounds.maxX + 1200f, pageBounds.maxY + 300f)
        val clamped = NotebookPageLayout.computeSafePlacementBounds(oversized, pageBounds, padding = 16f)
        assertTrue(clamped.width <= pageBounds.width - 31.9f)
        assertTrue(NotebookPageLayout.isStrictlyInsidePage(clamped, pageBounds))
    }

    @Test
    fun `relaxed EqualsSignDetector accepts natural slanted equals and OCR trailing equals while rejecting letters`() {
        // Slanted (~21 deg) natural '=' sign with length ratio ~1.7 and ~55% X overlap
        val bar1 = makeStroke("b1", listOf(100f to 200f, 140f to 215f), createdAt = 1000L)
        val bar2 = makeStroke("b2", listOf(112f to 222f, 136f to 230f), createdAt = 1250L)
        val detected = EqualsSignDetector.detectFromRecentStrokes(listOf(bar1, bar2))
        assertNotNull("Natural slanted '=' with >=40% X overlap should be detected", detected)

        // OCR trailing '=' fallback
        assertEquals("14 + 26", OfflineMathEvaluator.extractOcrTrailingEqualsExpression("14 + 26 ="))
        assertNull(OfflineMathEvaluator.extractOcrTrailingEqualsExpression("14 + 26"))

        // Anti-false-positive still blocks single letters and ordinary words
        assertFalse(OfflineMathEvaluator.isValidAutoMathExpression("e"))
        assertFalse(OfflineMathEvaluator.isValidAutoMathExpression("f"))
        assertFalse(OfflineMathEvaluator.isValidAutoMathExpression("el"))
        assertFalse(OfflineMathEvaluator.isValidAutoMathExpression("for"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("14 + 26"))
        assertTrue(OfflineMathEvaluator.isValidAutoMathExpression("2(3+4)"))
    }

    @Test
    fun `StrokeArcLengthResampler fills fast cross-screen sweeps continuously with interpolated pressure and tilt`() {
        // Simulate a fast sweep across 1200px with only 4 sparse raw hardware samples
        val fastRaw = listOf(
            StrokePoint(0f, 100f, p = 0.2f, tilt = 0.1f, rot = 0.0f, dt = 0L),
            StrokePoint(400f, 160f, p = 0.8f, tilt = 0.5f, rot = 0.6f, dt = 12L),
            StrokePoint(800f, 80f, p = 0.9f, tilt = 0.7f, rot = 1.2f, dt = 24L),
            StrokePoint(1200f, 140f, p = 0.3f, tilt = 0.2f, rot = 1.5f, dt = 36L),
        )
        val step = StrokeArcLengthResampler.computeStepDistance(currentStrokeWidth = 24f, brushSpacingFactor = 0.16f)
        assertTrue("Step distance must stay within 1.2..6.0px (got $step)", step in 1.2f..6.0f)

        val resampled = StrokeArcLengthResampler.resample(fastRaw, currentStrokeWidth = 24f, brushSpacingFactor = 0.16f)
        assertTrue("Fast 1200px sweep must generate dense smooth samples (got ${resampled.size})", resampled.size > 250)

        // Verify ZERO large gaps between any consecutive resampled points
        var maxGap = 0f
        for (i in 1 until resampled.size) {
            val d = hypot(resampled[i].x - resampled[i - 1].x, resampled[i].y - resampled[i - 1].y)
            if (d > maxGap) maxGap = d
        }
        assertTrue("No broken gaps allowed in resampled stroke (maxGap=$maxGap, step=$step)", maxGap <= step * 1.35f)

        // Verify pressure & tilt interpolation across mid-stroke
        val mid = resampled[resampled.size / 2]
        assertTrue(mid.p in 0.2f..0.95f)
        assertTrue(mid.tilt in 0.1f..0.75f)
    }
}
