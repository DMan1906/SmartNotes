package com.smartnotes.engine

import com.smartnotes.engine.brush.BrushEngine
import com.smartnotes.engine.grid.DynamicGridEngine
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.smart.RecognizedShapeKind
import com.smartnotes.engine.smart.ShapeSnapClassifier
import com.smartnotes.engine.smart.ShapeSnapRecognizer
import com.smartnotes.engine.smart.toShapeType
import com.smartnotes.engine.spatial.CanvasViewportController
import com.smartnotes.engine.spatial.ViewportConstraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveFieldFixesTest {

    @Test
    fun fix1AnalyticLodClampsExtremeZoomOutWithoutLoopsOrNan() {
        val stepAt008 = DynamicGridEngine.computeEffectiveStep(
            baseSpacingWorld = 40f,
            scale = 0.08f,
            minScreenSpacingPx = 22f,
        )
        // Screen spacing must stay >= 22px (no dense CPU/GPU explosion)
        assertTrue(stepAt008 * 0.08f >= 22f)

        // NaN or zero scale must never crash or return NaN
        val safeStep = DynamicGridEngine.computeEffectiveStep(40f, Float.NaN)
        assertTrue(safeStep.isFinite() && safeStep > 0f)

        val ctrl = CanvasViewportController(
            initialViewport = CameraViewport(0f, 0f, 1.0f),
            constraints = ViewportConstraints.forMode(DocumentMode.SKETCH),
        )
        ctrl.zoomAround(Float.NaN, 100f, 100f)
        assertTrue(ctrl.viewport.zoom.isFinite())
        ctrl.zoomAround(0.0001f, 100f, 100f)
        assertEquals(0.08f, ctrl.viewport.zoom, 1e-4f)
    }

    @Test
    fun fix3NearSquareSnapsToPerfectSharpSquareAndTriangleHasSharpCorners() {
        fun edge(x0: Float, y0: Float, x1: Float, y1: Float, offset: Int): List<StrokePoint> =
            (0 until 10).map { s ->
                val t = s / 10f
                StrokePoint(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, 0.6f, 0f, 0f, (offset + s) * 8L)
            }

        // Near-square (200x212 -> ~5.6% diff < 12%) must snap to SQUARE with exact 90° sharp vertices
        val sqPts = edge(100f, 100f, 300f, 102f, 0) +
            edge(300f, 102f, 298f, 312f, 10) +
            edge(298f, 312f, 102f, 310f, 20) +
            edge(102f, 310f, 100f, 103f, 30)
        val sq = ShapeSnapClassifier.classify(sqPts)!!
        assertEquals(RecognizedShapeKind.SQUARE, sq.kind)
        assertEquals(ShapeType.SQUARE, sq.kind.toShapeType())
        val sqStroke = VectorStroke(
            strokeId = "sq_1",
            layerId = "lyr_1",
            tool = BrushTool.TECHNICAL_PEN,
            color = "#FFFFFFFF",
            baseWidth = 3f,
            createdAt = 1L,
            bbox = BoundingBox.fromPoints(sq.snappedPoints),
            points = sq.snappedPoints,
            shapeType = sq.kind.toShapeType(),
        )
        assertTrue(sqStroke.isSharpPolygon)
        assertEquals(sqStroke.bbox.width, sqStroke.bbox.height, 1e-2f)

        // Triangle also flagged as sharp polygon; Circle is NOT sharp polygon
        assertTrue(sqStroke.copy(shapeType = ShapeType.TRIANGLE).isSharpPolygon)
        assertFalse(sqStroke.copy(shapeType = ShapeType.CIRCLE).isSharpPolygon)
    }

    @Test
    fun fix4ScribbleToEraseRejectsShadingAndRequiresOver50PercentOverlap() {
        // Tall rapid coloring/shading (height = 180 > 90f) MUST NOT trigger scribble erase!
        val shadingPts = (0..12).map { i ->
            StrokePoint(x = if (i % 2 == 0) 50f else 180f, y = 50f + i * 15f, p = 0.7f, tilt = 0.8f, rot = 0f, dt = i * 15L)
        }
        assertFalse(ShapeSnapRecognizer.isScribbleToErase(shadingPts))

        // Slow zig-zag (duration = 1200ms > 600ms) MUST NOT trigger scribble erase!
        val slowZigZag = (0..12).map { i ->
            StrokePoint(x = if (i % 2 == 0) 50f else 150f, y = 50f + i * 3f, p = 0.6f, tilt = 0f, rot = 0f, dt = i * 100L)
        }
        assertFalse(ShapeSnapRecognizer.isScribbleToErase(slowZigZag))

        // Overlap > 50% check
        val wordBox = BoundingBox(0f, 0f, 100f, 40f)
        assertTrue(ShapeSnapRecognizer.overlapsMoreThanHalf(wordBox, BoundingBox(0f, 0f, 70f, 40f)))
        assertFalse(ShapeSnapRecognizer.overlapsMoreThanHalf(wordBox, BoundingBox(75f, 0f, 120f, 40f)))
    }

    @Test
    fun fix5MultiBrushPhysicsRespondsToTiltShadingAndBarrelRoll() {
        val graphite = BrushEngine.defaultPreset(BrushTool.GRAPHITE_PENCIL)
        val upright = BrushEngine.evaluateStamp(StrokePoint(0f, 0f, 0.5f, tilt = 0.05f, rot = 0f, dt = 0L), graphite)
        val tilted = BrushEngine.evaluateStamp(StrokePoint(10f, 0f, 0.5f, tilt = 1.2f, rot = 0f, dt = 8L), graphite)
        // Tilting graphite pencil > 0.30 rad must dramatically widen stroke (>= 3.5x) & soften alpha
        assertTrue("Expected tilt shading >= 3.5x, got ${tilted.majorRadius / upright.majorRadius}", tilted.majorRadius >= upright.majorRadius * 3.5f)
        assertTrue(tilted.alpha < upright.alpha)

        val calligraphy = BrushEngine.defaultPreset(BrushTool.CALLIGRAPHY_PEN)
        val roll0 = BrushEngine.evaluateStamp(StrokePoint(0f, 0f, 0.6f, tilt = 0.2f, rot = 0.0f, dt = 0L), calligraphy)
        val roll90 = BrushEngine.evaluateStamp(StrokePoint(10f, 0f, 0.6f, tilt = 0.2f, rot = 1.57f, dt = 8L), calligraphy)
        assertTrue(kotlin.math.abs(roll0.majorRadius - roll90.majorRadius) > 0.5f)
    }
}
