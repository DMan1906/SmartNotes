package com.smartnotes.engine

import com.smartnotes.engine.math.EqualsSignDetector
import com.smartnotes.engine.math.OfflineMathEvaluator
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMathEvaluatorTest {

    @Test
    fun evaluatesArithmeticFunctionsVariablesUnitsAnd2DPlotOffline() {
        // Basic arithmetic: 15 + 27 = -> 42
        val basic = OfflineMathEvaluator.evaluateScript("15 + 27 =")
        assertEquals("42", basic.latestDisplayAnswer)

        // Persistent variables + functions + mixed units
        val script = """
            x = 12
            y = 3
            x * y + 5 =
            sqrt(16) + abs(-3) =
            120 mm + 4.5 inch =
            100 °C -> °F =
            y = x^2 - 4
        """.trimIndent()
        val summary = OfflineMathEvaluator.evaluateScript(script)

        assertEquals(41.0, summary.lineResults[2].numericValue!!, 1e-4)
        assertEquals(7.0, summary.lineResults[3].numericValue!!, 1e-4)
        assertEquals(234.3, summary.lineResults[4].numericValue!!, 0.05)
        assertEquals("mm", summary.lineResults[4].unit)
        assertEquals(212.0, summary.lineResults[5].numericValue!!, 0.01)
        assertNotNull(summary.latestPlot)
        assertTrue(summary.latestPlot!!.samples.size > 50)
        // Verify y = x^2 - 4 at x = 0 gives y = -4
        val atZero = summary.latestPlot!!.samples.minBy { kotlin.math.abs(it.x) }
        assertEquals(-4.0, atZero.y, 0.05)
    }

    @Test
    fun detectsHandwrittenEqualsSignFromTwoParallelHorizontalStrokes() {
        fun bar(y: Float, id: String) = VectorStroke(
            strokeId = id,
            layerId = "lyr_main",
            tool = BrushTool.FOUNTAIN_PEN,
            color = "#FFFFFFFF",
            baseWidth = 3f,
            createdAt = 1000L,
            bbox = BoundingBox(300f, y, 336f, y + 3f),
            points = listOf(
                StrokePoint(300f, y, 0.6f, 0f, 0f, 0L),
                StrokePoint(336f, y + 2f, 0.6f, 0f, 0f, 10L),
            ),
        )
        val detected = EqualsSignDetector.detectFromRecentStrokes(listOf(bar(100f, "s1"), bar(114f, "s2")))
        assertNotNull(detected)
        assertTrue(detected!!.resultAnchorX > 336f)
    }
}
