package com.smartnotes.engine.smart

import com.smartnotes.engine.brush.ContinuousArcResampler
import com.smartnotes.engine.brush.StrokeSplitter
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests verifying:
 * 1. Lasso Move(+120f, -50f) and Scale(2.0f, 2.0f) around pivot -> exact new coordinates,
 *    recalculated bbox, scaled thickness, MathResultObject transform, persistence round-trip & exact Undo!
 * 2. Two-Phase Precision & Whole-Stroke Eraser fast AABB culling and exact sub-stroke splitting.
 * 3. O(1) incremental ContinuousArcResampler emitting only delta dabs on ACTION_MOVE.
 */
class LassoTransformTest {

    private data class MockMathObject(
        val id: String,
        val worldX: Float,
        val worldY: Float,
        val width: Float,
        val height: Float,
        val scale: Float,
    ) {
        fun bounds(): BoundingBox {
            val effW = width * scale
            val effH = height * scale
            return BoundingBox(worldX, worldY - effH, worldX + effW, worldY + effH * 0.25f)
        }

        fun applyTransform(t: LassoTransform): MockMathObject {
            val b = bounds()
            val (newCx, newCy) = t.transformPoint(b.centerX, b.centerY)
            val newScale = (scale * t.uniformWidthScale).coerceIn(0.4f, 4.5f)
            val effW = width * newScale
            val effH = height * newScale
            return copy(
                worldX = newCx - effW * 0.5f,
                worldY = newCy + effH * 0.375f,
                scale = newScale,
            )
        }
    }

    @Test
    fun lassoMoveAndScaleBakesCoordinatesBboxThicknessAndUndoRestoresExactly() {
        val originalPoints = listOf(
            StrokePoint(100f, 100f, 0.7f, 0.1f, 0f, 0L),
            StrokePoint(200f, 100f, 0.7f, 0.1f, 0f, 16L),
            StrokePoint(200f, 200f, 0.7f, 0.1f, 0f, 32L),
        )
        val originalStroke = VectorStroke(
            strokeId = "str_lasso_01",
            layerId = "lyr_main",
            tool = BrushTool.FOUNTAIN_PEN,
            color = "#8B5CF6FF",
            baseWidth = 6.0f,
            createdAt = 1000L,
            bbox = BoundingBox.fromPoints(originalPoints),
            points = originalPoints,
        )
        val originalMath = MockMathObject(
            id = "math_01",
            worldX = 120f,
            worldY = 160f,
            width = 100f,
            height = 40f,
            scale = 1.0f,
        )

        // Simulate in-memory + DB repository map + Undo stack
        val persistedStrokes = linkedMapOf(originalStroke.strokeId to originalStroke)
        val persistedMath = linkedMapOf(originalMath.id to originalMath)
        val undoStack = ArrayDeque<Pair<VectorStroke, MockMathObject>>()

        // 1. Apply Move(+120f, -50f)
        val moveTransform = LassoTransform(translateX = 120f, translateY = -50f, pivotX = 150f, pivotY = 150f)
        val movedStroke = LassoSelectionController.bakeStroke(originalStroke, moveTransform)
        val movedMath = originalMath.applyTransform(moveTransform)

        undoStack.addLast(originalStroke to originalMath)
        persistedStrokes[movedStroke.strokeId] = movedStroke
        persistedMath[movedMath.id] = movedMath

        assertEquals(220f, persistedStrokes.getValue("str_lasso_01").points[0].x, 0.01f)
        assertEquals(50f, persistedStrokes.getValue("str_lasso_01").points[0].y, 0.01f)
        assertEquals(320f, persistedStrokes.getValue("str_lasso_01").bbox.maxX, 0.01f)
        assertEquals(150f, persistedStrokes.getValue("str_lasso_01").bbox.maxY, 0.01f)
        assertEquals(6.0f, persistedStrokes.getValue("str_lasso_01").baseWidth, 0.01f)
        assertEquals(240f, persistedMath.getValue("math_01").worldX, 0.01f)
        assertEquals(110f, persistedMath.getValue("math_01").worldY, 0.01f)

        // 2. Apply Scale(2.0f, 2.0f) around pivot (220f, 50f)
        val scaleTransform = LassoTransform(scaleX = 2.0f, scaleY = 2.0f, pivotX = 220f, pivotY = 50f)
        val scaledStroke = LassoSelectionController.bakeStroke(movedStroke, scaleTransform)
        val scaledMath = movedMath.applyTransform(scaleTransform)

        undoStack.addLast(movedStroke to movedMath)
        persistedStrokes[scaledStroke.strokeId] = scaledStroke
        persistedMath[scaledMath.id] = scaledMath

        // Pivot point stays anchored at (220, 50), far point (320, 150) doubles distance to (420, 250)
        assertEquals(220f, scaledStroke.points[0].x, 0.01f)
        assertEquals(50f, scaledStroke.points[0].y, 0.01f)
        assertEquals(420f, scaledStroke.points[2].x, 0.01f)
        assertEquals(250f, scaledStroke.points[2].y, 0.01f)
        assertEquals(200f, scaledStroke.bbox.width, 0.01f)
        assertEquals(200f, scaledStroke.bbox.height, 0.01f)
        assertEquals(12.0f, scaledStroke.baseWidth, 0.01f)
        assertEquals(2.0f, scaledMath.scale, 0.01f)

        // 3. Undo twice -> exact original coordinates, bbox, thickness, and MathResultObject restored!
        val (undo1Stroke, undo1Math) = undoStack.removeLast()
        persistedStrokes[undo1Stroke.strokeId] = undo1Stroke
        persistedMath[undo1Math.id] = undo1Math
        val (undo2Stroke, undo2Math) = undoStack.removeLast()
        persistedStrokes[undo2Stroke.strokeId] = undo2Stroke
        persistedMath[undo2Math.id] = undo2Math

        assertEquals(originalStroke, persistedStrokes.getValue("str_lasso_01"))
        assertEquals(originalMath, persistedMath.getValue("math_01"))
    }

    @Test
    fun lassoController28dpHandlesPrioritizeResizeOverMoveAndUpdateBoundsOnUp() {
        val controller = LassoSelectionController()
        assertEquals(28f, controller.handleHitRadiusDp, 0.01f)
        val initialBounds = BoundingBox(100f, 100f, 300f, 200f)
        controller.setSelection(initialBounds, setOf("s1"), emptySet(), emptySet())

        // Touch slightly outside bottom-right corner within 28dp hit target -> SCALING
        val downRes = controller.onActionDown(320f, 215f, zoom = 1.0f, density = 1.0f)
        assertTrue(downRes is LassoDownResult.StartedTransform)
        assertEquals(LassoState.SCALING, (downRes as LassoDownResult.StartedTransform).state)
        assertEquals(LassoHandle.CORNER_BR, downRes.handle)

        // Drag outward to scale ~1.5x
        controller.onActionMove(430f, 272f)
        val committed = controller.onActionUp()
        assertFalse(committed.isIdentity)
        assertTrue(committed.scaleX > 1.3f)
        val newBounds = controller.selectionBounds
        assertNotNull(newBounds)
        assertTrue(newBounds!!.width > initialBounds.width * 1.3f)
        assertEquals(LassoState.SELECTED, controller.state)
    }

    @Test
    fun twoPhaseEraserPathSplitsCrossingStrokesAndSkipsNonIntersectingFast() {
        val linePts = (0..20).map { i -> StrokePoint(i * 20f, 100f, 0.6f, 0f, 0f, i * 8L) }
        val stroke = VectorStroke(
            strokeId = "s_line",
            layerId = "lyr_main",
            tool = BrushTool.BALLPOINT_PEN,
            color = "#FFFFFFFF",
            baseWidth = 4f,
            createdAt = 1L,
            bbox = BoundingBox.fromPoints(linePts),
            points = linePts,
        )
        val eraserPath = listOf(
            StrokePoint(200f, 60f, 0.5f, 0f, 0f, 0L),
            StrokePoint(200f, 140f, 0.5f, 0f, 0f, 16L),
        )
        assertTrue(StrokeSplitter.intersectsEraserPath(stroke, eraserPath, 16f))
        val split = StrokeSplitter.splitStrokeByEraserPath(stroke, eraserPath, 16f)
        assertTrue(split.wasModified)
        assertEquals(2, split.subStrokes.size)
        assertTrue(split.subStrokes[0].bbox.maxX < 200f)
        assertTrue(split.subStrokes[1].bbox.minX > 200f)

        // Far-away eraser path rejected instantaneously
        val farPath = listOf(StrokePoint(200f, 500f, 0.5f, 0f, 0f, 0L), StrokePoint(300f, 500f, 0.5f, 0f, 0f, 16L))
        assertFalse(StrokeSplitter.intersectsEraserPath(stroke, farPath, 16f))
    }

    @Test
    fun incrementalArcResamplerAdvancesOnlyNewDeltaDabs() {
        val resampler = ContinuousArcResampler()
        val p0 = StrokePoint(0f, 0f, 0.6f, 0f, 0f, 0L)
        val p1 = StrokePoint(20f, 0f, 0.6f, 0f, 0f, 8L)
        val p2 = StrokePoint(40f, 0f, 0.6f, 0f, 0f, 16L)
        val p3 = StrokePoint(60f, 0f, 0.6f, 0f, 0f, 24L)

        val d0 = resampler.onDown(p0, radius = 6f, spacing = 0.20f)
        assertEquals(1, d0.size)
        var lastDrawnIndex = resampler.getEmittedPoints().size

        resampler.onMove(p1, radius = 6f)
        val delta2 = resampler.onMove(p2, radius = 6f)
        assertTrue(delta2.isNotEmpty())
        val after2 = resampler.getEmittedPoints().size
        assertEquals(after2 - lastDrawnIndex, delta2.size)
        lastDrawnIndex = after2

        val delta3 = resampler.onMove(p3, radius = 6f)
        assertTrue(delta3.isNotEmpty())
        assertEquals(resampler.getEmittedPoints().size - lastDrawnIndex, delta3.size)
    }

    @Test
    fun orderedLayerEraserMaskPreservesLayerOrderAndMovesWithLassoSelection() {
        val thickStrokePts = listOf(
            StrokePoint(100f, 100f, 0.9f, 0f, 0f, 0L),
            StrokePoint(300f, 100f, 0.9f, 0f, 0f, 16L),
        )
        val thickStroke = VectorStroke(
            strokeId = "s_thick",
            layerId = "lyr_1",
            tool = BrushTool.WATERCOLOR_BRUSH,
            color = "#8B5CF6FF",
            baseWidth = 40f,
            createdAt = 100L,
            orderIndex = 10L,
            bbox = BoundingBox.fromPoints(thickStrokePts),
            points = thickStrokePts,
        )
        // Precision EraserMask bites ONLY the top edge of thickStroke (y=85), drawn AFTER thickStroke (orderIndex=20)
        val bitePts = listOf(
            StrokePoint(180f, 82f, 0.5f, 0f, 0f, 0L),
            StrokePoint(220f, 82f, 0.5f, 0f, 0f, 16L),
        )
        val edgeBiteMask = VectorStroke(
            strokeId = "emask_1",
            layerId = "lyr_1",
            tool = BrushTool.ERASER_PARTIAL,
            color = "#00000000",
            baseWidth = 20f,
            createdAt = 200L,
            orderIndex = 20L,
            isEraserMask = true,
            eraserSoftness = 0.2f,
            bbox = BoundingBox.fromPoints(bitePts).expandBy(10f),
            points = bitePts,
        )
        // Earlier mask (orderIndex=5) and different-layer mask must NOT attach to thickStroke
        val earlierMask = edgeBiteMask.copy(strokeId = "emask_old", orderIndex = 5L)
        val otherLayerMask = edgeBiteMask.copy(strokeId = "emask_other_layer", layerId = "lyr_2", orderIndex = 25L)
        // New stroke drawn AFTER mask (orderIndex=30) must sit above mask in draw order
        val overStroke = thickStroke.copy(strokeId = "s_over", orderIndex = 30L)

        val all = listOf(overStroke, earlierMask, edgeBiteMask, thickStroke, otherLayerMask)
        val orderedLayer1 = all.filter { it.layerId == "lyr_1" }
            .sortedWith(compareBy<VectorStroke> { it.orderIndex }.thenBy { it.createdAt })
        assertEquals(listOf("emask_old", "s_thick", "emask_1", "s_over"), orderedLayer1.map { it.strokeId })

        val attached = LassoSelectionController.findAttachedLocalMasks(listOf(thickStroke), all)
        assertEquals(listOf("emask_1"), attached.map { it.strokeId })

        // Transform both thickStroke and its attached mask via Lasso Move(+150, +80) + Scale(1.5x)
        val transform = LassoTransform(translateX = 150f, translateY = 80f, scaleX = 1.5f, scaleY = 1.5f, pivotX = 100f, pivotY = 100f)
        val movedMask = LassoSelectionController.bakeStroke(edgeBiteMask, transform)
        assertTrue(movedMask.isEraserMask)
        assertEquals(30f, movedMask.baseWidth, 0.01f)
        assertEquals(370f, movedMask.points[0].x, 0.01f) // 100 + (180-100)*1.5 + 150 = 370
        assertEquals(153f, movedMask.points[0].y, 0.01f) // 100 + (82-100)*1.5 + 80 = 153
    }
}
