package com.smartnotes.engine

import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.smart.RecognizedShapeKind
import com.smartnotes.engine.smart.ShapeHoldDetector
import com.smartnotes.engine.smart.ShapeSnapClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ShapeSnapClassifierTest {

    private fun pt(x: Float, y: Float, i: Int) =
        StrokePoint(x = x, y = y, p = 0.6f, tilt = 0.1f, rot = 0f, dt = i * 8L)

    @Test
    fun classifiesNoisyStraightLineAndSnapsHorizontalAngle() {
        val pts = (0..18).map { i ->
            val noiseY = if (i % 2 == 0) 2.5f else -2.0f
            pt(x = 50f + i * 20f, y = 200f + i * 0.4f + noiseY, i = i)
        }
        val res = ShapeSnapClassifier.classify(pts)
        assertNotNull(res)
        assertEquals(RecognizedShapeKind.LINE, res!!.kind)
        // Angle was ~1.1 deg (< 5 deg) -> snapped cleanly to horizontal 0 deg
        assertEquals(res.snappedPoints.first().y, res.snappedPoints.last().y, 1e-2f)

        // Live resize before pen lift moves endpoint dynamically
        val resized = ShapeSnapClassifier.adjustLiveShape(res, 600f, 350f)
        assertEquals(600f, resized.snappedPoints.last().x, 1e-2f)
    }

    @Test
    fun classifiesNoisyCircleAndEllipseAccurately() {
        // Circle with realistic hand jitter
        val circlePts = (0..40).map { i ->
            val a = (2.0 * PI * i) / 40.0
            val r = 100f + if (i % 3 == 0) 4f else -3f
            pt(300f + cos(a).toFloat() * r, 300f + sin(a).toFloat() * r, i)
        }
        val circle = ShapeSnapClassifier.classify(circlePts)
        assertEquals(RecognizedShapeKind.CIRCLE, circle?.kind)

        // Live radius resize while pen stays pressed
        val bigger = ShapeSnapClassifier.adjustLiveShape(circle!!, 500f, 300f)
        assertEquals(200f, bigger.initialRadiusX, 2f)

        // Wide Ellipse (aspect ratio ~2.0)
        val ellipsePts = (0..40).map { i ->
            val a = (2.0 * PI * i) / 40.0
            pt(300f + cos(a).toFloat() * 180f, 300f + sin(a).toFloat() * 85f, i)
        }
        val ellipse = ShapeSnapClassifier.classify(ellipsePts)
        assertEquals(RecognizedShapeKind.ELLIPSE, ellipse?.kind)
    }

    @Test
    fun classifiesNoisyTriangleAndRectangleViaRdp() {
        fun lerpEdge(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int, offset: Int): List<StrokePoint> =
            (0 until steps).map { s ->
                val t = s.toFloat() / steps
                val jitter = if (s % 2 == 0) 2f else -2f
                pt(x0 + (x1 - x0) * t + jitter, y0 + (y1 - y0) * t - jitter, offset + s)
            }

        // Triangle
        val triPts = lerpEdge(100f, 300f, 250f, 80f, 12, 0) +
            lerpEdge(250f, 80f, 400f, 300f, 12, 12) +
            lerpEdge(400f, 300f, 102f, 298f, 12, 24)
        val tri = ShapeSnapClassifier.classify(triPts)
        assertEquals(RecognizedShapeKind.TRIANGLE, tri?.kind)

        // Rectangle
        val rectPts = lerpEdge(100f, 100f, 340f, 102f, 10, 0) +
            lerpEdge(340f, 102f, 338f, 260f, 10, 10) +
            lerpEdge(338f, 260f, 102f, 258f, 10, 20) +
            lerpEdge(102f, 258f, 100f, 104f, 10, 30)
        val rect = ShapeSnapClassifier.classify(rectPts)
        assertEquals(RecognizedShapeKind.RECTANGLE, rect?.kind)
    }

    @Test
    fun holdDetectorIgnoresSub14dpMicroTremorAndTriggersWhenStationary() {
        var scheduledCallback: (() -> Unit)? = null
        var timerResets = 0
        var snapped = false

        val detector = ShapeHoldDetector(
            jitterTolerancePx = 28f, // 14dp at 2x density
            minArcLengthPx = 48f,
            holdDelayMs = 450L,
            scheduleTimer = { _, cb ->
                timerResets += 1
                scheduledCallback = cb
            },
            cancelTimer = { scheduledCallback = null },
        )

        detector.onDown(0f, 0f) { snapped = true }
        // Draw a 160px line (exceeds 48px min arc & >= 8 samples)
        for (i in 1..10) {
            detector.onMove(i * 16f, 0f) { snapped = true }
        }
        val resetsAfterDrawing = timerResets

        // Micro-tremor of 6px around final anchor (160, 0) MUST NOT reset the hold timer!
        detector.onMove(164f, 3f) { snapped = true }
        detector.onMove(157f, -4f) { snapped = true }
        detector.onMove(162f, 2f) { snapped = true }
        assertEquals(resetsAfterDrawing, timerResets)

        // Simulate 450ms timer expiring while stylus is completely still
        scheduledCallback?.invoke()
        assertTrue(snapped)
    }
}
