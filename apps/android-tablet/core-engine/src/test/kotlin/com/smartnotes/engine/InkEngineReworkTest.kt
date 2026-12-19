package com.smartnotes.engine

import com.smartnotes.engine.brush.ContinuousArcResampler
import com.smartnotes.engine.brush.ConvexStrokeGeometry
import com.smartnotes.engine.brush.ProBrushEngine
import com.smartnotes.engine.brush.StrokeSplitter
import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.ShapeType
import com.smartnotes.engine.model.StrokeBrushParams
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.profile.WorkspaceToolProfile
import com.smartnotes.engine.smart.LassoDownResult
import com.smartnotes.engine.smart.LassoHandle
import com.smartnotes.engine.smart.LassoSelectionController
import com.smartnotes.engine.smart.LassoState
import com.smartnotes.engine.smart.LassoTransform
import com.smartnotes.engine.spatial.TileGridMath
import com.smartnotes.engine.stylus.FilterTouchSample
import com.smartnotes.engine.stylus.InputFilterResult
import com.smartnotes.engine.stylus.InputRejectionFilter
import com.smartnotes.engine.stylus.PointerKind
import com.smartnotes.engine.stylus.PointerPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class InkEngineReworkTest {

    // =========================================================================
    // ACCEPTANCE CRITERION 1: PRECISION / PARTIAL ERASER (StrokeSplitter)
    // =========================================================================
    @Test
    fun `1A StrokeSplitter splits straight line with exact circle-segment intersections and interpolated attributes`() {
        val line = VectorStroke(
            strokeId = "line_1",
            layerId = "lyr_main",
            tool = BrushTool.FOUNTAIN_PEN,
            color = "#3B82F6FF",
            baseWidth = 6f,
            createdAt = 1000L,
            bbox = BoundingBox(0f, 0f, 200f, 0f),
            points = listOf(
                StrokePoint(0f, 0f, p = 0.2f, tilt = 0.1f, rot = 0.0f, dt = 0L),
                StrokePoint(200f, 0f, p = 1.0f, tilt = 0.5f, rot = 1.0f, dt = 200L),
            ),
            brushParams = StrokeBrushParams("fountain_pen", opacity = 0.9f),
        )

        val split = StrokeSplitter.splitStrokeByCircle(line, eraserX = 100f, eraserY = 0f, eraserRadius = 20f)
        assertTrue(split.wasModified)
        assertEquals("Middle erase must produce 2 independent sub-strokes", 2, split.subStrokes.size)

        val left = split.subStrokes[0]
        val right = split.subStrokes[1]

        // Exact intersection endpoints: x = 80 and x = 120
        assertEquals(0f, left.points.first().x, 1e-2f)
        assertEquals(80f, left.points.last().x, 1e-2f)
        assertEquals(120f, right.points.first().x, 1e-2f)
        assertEquals(200f, right.points.last().x, 1e-2f)

        // Pressure interpolated linearly: at x=80 (t=0.4), p = 0.2 + 0.8 * 0.4 = 0.52
        assertEquals(0.52f, left.points.last().p, 1e-2f)
        // At x=120 (t=0.6), p = 0.2 + 0.8 * 0.6 = 0.68
        assertEquals(0.68f, right.points.first().p, 1e-2f)

        // Metadata strictly preserved
        assertEquals(line.tool, left.tool)
        assertEquals(line.color, left.color)
        assertEquals(line.baseWidth, left.baseWidth, 1e-4f)
        assertEquals(line.layerId, left.layerId)
        assertEquals(line.brushParams, left.brushParams)
        assertTrue(left.strokeId != right.strokeId)
    }

    @Test
    fun `1B StrokeSplitter densifies closed Rectangle and Circle so a single side or arc can be erased cleanly`() {
        // 4-vertex closed rectangle (0,0)-(100,0)-(100,100)-(0,100)
        val rectPts = listOf(
            StrokePoint(0f, 0f, 0.7f, 0f, 0f, 0L),
            StrokePoint(100f, 0f, 0.7f, 0f, 0f, 10L),
            StrokePoint(100f, 100f, 0.7f, 0f, 0f, 20L),
            StrokePoint(0f, 100f, 0.7f, 0f, 0f, 30L),
        )
        val rect = VectorStroke(
            strokeId = "rect_1",
            layerId = "lyr_main",
            tool = BrushTool.TECHNICAL_PEN,
            color = "#FFFFFFFF",
            baseWidth = 3f,
            createdAt = 1L,
            bbox = BoundingBox.fromPoints(rectPts),
            points = rectPts,
            shapeType = ShapeType.RECTANGLE,
        )

        // Erase middle of top edge (50, 0, r=15) -> leaves 1 continuous open 3-sided contour!
        val rectSplit = StrokeSplitter.splitStrokeByCircle(rect, eraserX = 50f, eraserY = 0f, eraserRadius = 15f)
        assertTrue(rectSplit.wasModified)
        assertEquals("Single-edge cut on closed rectangle should yield 1 seamless open contour", 1, rectSplit.subStrokes.size)
        assertEquals(ShapeType.FREEHAND, rectSplit.subStrokes[0].shapeType)
        // Remaining perimeter should be ~400 - 30 = 370
        val remainingLen = StrokeSplitter.polylineLength(rectSplit.subStrokes[0].points)
        assertTrue("Expected ~370 perimeter remaining, got $remainingLen", remainingLen in 360f..380f)

        // Circle radius 50 centered at (0, 0)
        val circlePts = (0..48).map { i ->
            val a = (2.0 * PI * i) / 48.0
            StrokePoint(cos(a).toFloat() * 50f, sin(a).toFloat() * 50f, 0.6f, 0f, 0f, i * 4L)
        }
        val circle = VectorStroke(
            strokeId = "circ_1",
            layerId = "lyr_main",
            tool = BrushTool.TECHNICAL_PEN,
            color = "#FFFFFFFF",
            baseWidth = 3f,
            createdAt = 2L,
            bbox = BoundingBox.fromPoints(circlePts),
            points = circlePts,
            shapeType = ShapeType.CIRCLE,
        )
        // Cut top (0, -50) AND bottom (0, +50) -> splits circle into 2 symmetric left & right arcs!
        val cut1 = StrokeSplitter.splitStrokeByCircle(circle, 0f, -50f, 15f)
        assertEquals(1, cut1.subStrokes.size)
        val cut2 = StrokeSplitter.splitStrokeByCircle(cut1.subStrokes[0], 0f, 50f, 15f)
        assertEquals("Cutting top & bottom of circle must yield 2 independent arcs", 2, cut2.subStrokes.size)
    }

    @Test
    fun `1C Default eraser in all modes is ERASER_PARTIAL (Precision)`() {
        assertTrue(WorkspaceToolProfile.forMode(DocumentMode.NOTEBOOK).defaultDockSlots.contains(BrushTool.ERASER_PARTIAL))
        assertTrue(WorkspaceToolProfile.forMode(DocumentMode.SKETCH).defaultDockSlots.contains(BrushTool.ERASER_PARTIAL))
        assertTrue(WorkspaceToolProfile.forMode(DocumentMode.DRAWING).defaultDockSlots.contains(BrushTool.ERASER_PARTIAL))
    }

    // =========================================================================
    // ACCEPTANCE CRITERION 2: 4-LAYER INPUT REJECTION & ZERO STRAY DOTS
    // =========================================================================
    @Test
    fun `2A 4-layer filter rejects non-stylus when drawWithFingers=false, enforces FLAG_CANCELED and 500ms stylus lockout`() {
        val filter = InputRejectionFilter(density = 2.0f)

        // Layer 1A: drawWithFingers == false -> reject FINGER, PALM, MOUSE 100%
        val fingerDown = FilterTouchSample(1, PointerKind.FINGER, PointerPhase.DOWN, 100f, 100f, 0.5f, 0.5f, 0f, 0f, 1000L)
        assertEquals(InputFilterResult.Rejected, filter.processSample(fingerDown, drawWithFingers = false))
        val mouseDown = fingerDown.copy(pointerKind = PointerKind.MOUSE)
        assertEquals(InputFilterResult.Rejected, filter.processSample(mouseDown, drawWithFingers = false))
        val palmDown = fingerDown.copy(pointerKind = PointerKind.PALM)
        assertEquals(InputFilterResult.Rejected, filter.processSample(palmDown, drawWithFingers = false))

        // Layer 2: Stylus hover records activity -> blocks FINGER for 500ms EVEN when drawWithFingers == true!
        filter.recordStylusActivity(2000L)
        assertTrue(filter.isStylusProximityLocked(2250L))
        assertEquals(
            InputFilterResult.Rejected,
            filter.processSample(fingerDown.copy(timestampMs = 2300L), drawWithFingers = true),
        )
        // After >500ms elapsed, finger drawing is allowed again when drawWithFingers == true
        assertFalse(filter.isStylusProximityLocked(2550L))
        assertEquals(
            InputFilterResult.Buffered,
            filter.processSample(fingerDown.copy(timestampMs = 2550L), drawWithFingers = true),
        )
        // Layer 1B: FLAG_CANCELED on UP immediately cancels and NEVER commits!
        val canceledUp = fingerDown.copy(phase = PointerPhase.UP, timestampMs = 2620L, isCanceledFlag = true)
        assertEquals(InputFilterResult.CancelAndDiscard, filter.processSample(canceledUp, drawWithFingers = true))
    }

    @Test
    fun `2B Speculative Anti-Dot Buffer discards 2nd-finger pinch and large palm, and Micro-Tap filter rejects noise but keeps real dots`() {
        val filter = InputRejectionFilter(density = 2.0f) // 3dp = 6px, 35dp = 70px

        // Layer 3A: Finger down held in buffer -> 2nd finger arrives at 20ms -> discarded with ZERO dots!
        val fDown = FilterTouchSample(1, PointerKind.FINGER, PointerPhase.DOWN, 100f, 100f, 0.4f, 0.4f, 0f, 0f, 5000L)
        assertEquals(InputFilterResult.Buffered, filter.processSample(fDown, drawWithFingers = true))
        assertEquals(InputFilterResult.CancelAndDiscard, filter.onMultiTouchStarted())

        // Layer 3B: Large palm (touchMajor = 80px > 35dp) during buffer -> discarded!
        assertEquals(InputFilterResult.Buffered, filter.processSample(fDown.copy(timestampMs = 6000L), drawWithFingers = true))
        val palmMove = fDown.copy(phase = PointerPhase.MOVE, screenX = 102f, timestampMs = 6015L, touchMajorPx = 80f)
        assertEquals(InputFilterResult.CancelAndDiscard, filter.processSample(palmMove, drawWithFingers = true))

        // Layer 4A: 1-point ghost digitizer noise (duration = 6ms < 12ms, pressure = 0.002f <= 0.005f) -> DISCARDED!
        val ghostDown = FilterTouchSample(2, PointerKind.STYLUS, PointerPhase.DOWN, 200f, 200f, 0.002f, 0.002f, 0f, 0f, 7000L)
        assertEquals(InputFilterResult.Buffered, filter.processSample(ghostDown, drawWithFingers = false))
        val ghostUp = ghostDown.copy(phase = PointerPhase.UP, timestampMs = 7006L)
        assertEquals(InputFilterResult.CancelAndDiscard, filter.processSample(ghostUp, drawWithFingers = false))

        // Layer 4B: Intentional stylus dot (dot on 'i' / period '.', real pressure = 0.25f > 0.02f) -> COMMITTED!
        val dotDown = FilterTouchSample(3, PointerKind.STYLUS, PointerPhase.DOWN, 300f, 300f, 0.25f, 0.25f, 0.1f, 0f, 8000L)
        assertEquals(InputFilterResult.Buffered, filter.processSample(dotDown, drawWithFingers = false))
        val dotUp = dotDown.copy(phase = PointerPhase.UP, timestampMs = 8035L)
        val commitRes = filter.processSample(dotUp, drawWithFingers = false)
        assertTrue("Intentional stylus dot must commit cleanly", commitRes is InputFilterResult.CommitStroke)
    }

    // =========================================================================
    // ACCEPTANCE CRITERION 3: ZERO SELF-INTERSECTION HOLES / BOWTIES
    // =========================================================================
    @Test
    fun `3 ConvexStrokeGeometry produces strictly convex capsules and chisel hulls even on self-crossing figure-8 loops`() {
        // Generate a tight figure-8 / hairpin self-intersecting stroke
        val loopPts = (0..60).map { i ->
            val t = (i / 60f) * 2f * PI.toFloat()
            val x = 200f + sin(t) * 80f
            val y = 200f + sin(2f * t) * 50f
            val p = (0.25f + 0.7f * sin(t * 0.5f)).coerceIn(0.2f, 1f)
            StrokePoint(x, y, p = p, tilt = 0.2f, rot = 0.45f, dt = i * 8L)
        }

        // Highlighter chisel strip: EVERY segment hull must be strictly convex!
        val hlCfg = ProBrushEngine.defaultToolConfig(BrushTool.HIGHLIGHTER)
        val chiselHulls = ConvexStrokeGeometry.buildChiselStrip(loopPts, hlCfg.thickness, hlCfg.params, BrushTool.HIGHLIGHTER)
        assertEquals(loopPts.size - 1, chiselHulls.size)
        for ((idx, hull) in chiselHulls.withIndex()) {
            assertTrue("Chisel hull #$idx must have 3..8 vertices", hull.count in 3..8)
            assertTrue(
                "Chisel hull #$idx must be strictly convex (zero bowtie/self-intersection)",
                ConvexStrokeGeometry.isConvexPolygon(hull.xs, hull.ys, hull.count),
            )
        }

        // Fountain Pen capsule strip: EVERY capsule quad must be strictly convex!
        val fpCfg = ProBrushEngine.defaultToolConfig(BrushTool.FOUNTAIN_PEN)
        val capsules = ConvexStrokeGeometry.buildCapsuleStrip(loopPts, fpCfg.thickness, fpCfg.params, BrushTool.FOUNTAIN_PEN)
        assertEquals(loopPts.size - 1, capsules.size)
        for ((idx, cap) in capsules.withIndex()) {
            if (cap.hasQuad) {
                val xs = floatArrayOf(cap.q0x, cap.q1x, cap.q2x, cap.q3x)
                val ys = floatArrayOf(cap.q0y, cap.q1y, cap.q2y, cap.q3y)
                assertTrue(
                    "Capsule quad #$idx must be strictly convex (zero bowtie/self-intersection)",
                    ConvexStrokeGeometry.isConvexPolygon(xs, ys, 4),
                )
            }
        }
    }

    // =========================================================================
    // ACCEPTANCE CRITERION 4: CONTINUOUS ARC RESAMPLER & TILED CACHE MATH
    // =========================================================================
    @Test
    fun `4A ContinuousArcResampler preserves residualDistance across ACTION_MOVE calls with zero gaps and guaranteed DOWN+UP stamps`() {
        val radius = 10f
        val spacing = 0.20f // step = 2.0f
        val resampler = ContinuousArcResampler(radius, spacing)

        val raw = listOf(
            StrokePoint(0f, 100f, p = 0.2f, tilt = 0.1f, rot = 0.0f, dt = 0L),
            StrokePoint(350f, 180f, p = 0.7f, tilt = 0.4f, rot = 0.5f, dt = 10L),
            StrokePoint(750f, 60f, p = 0.95f, tilt = 0.6f, rot = 1.0f, dt = 20L),
            StrokePoint(1150f, 190f, p = 0.8f, tilt = 0.5f, rot = 1.4f, dt = 30L),
            StrokePoint(1500f, 110f, p = 0.3f, tilt = 0.2f, rot = 1.8f, dt = 40L),
        )

        val downPts = resampler.onDown(raw[0], radius, spacing)
        assertEquals("Guaranteed stamp at ACTION_DOWN", 1, downPts.size)
        for (i in 1 until raw.lastIndex) {
            resampler.onMove(raw[i], radius)
        }
        val upPts = resampler.onUp(raw.last())
        assertTrue("Guaranteed closing stamps at ACTION_UP", upPts.isNotEmpty())

        val all = resampler.getEmittedPoints()
        assertEquals(raw.first().x, all.first().x, 1e-3f)
        assertEquals(raw.last().x, all.last().x, 1e-3f)
        assertTrue("Expected dense resampled curve (>600 pts), got ${all.size}", all.size > 600)

        val expectedStep = ContinuousArcResampler.computeStep(radius, spacing)
        assertEquals(2.0f, expectedStep, 1e-4f)
        var maxGap = 0f
        for (i in 1 until all.size) {
            val g = hypot(all[i].x - all[i - 1].x, all[i].y - all[i - 1].y)
            if (g > maxGap) maxGap = g
        }
        assertTrue("ZERO broken gaps allowed (maxGap=$maxGap, step=$expectedStep)", maxGap <= expectedStep * 1.35f)
    }

    @Test
    fun `4B TileGridMath quantizes power-of-2 LOD buckets and maps strokes cleanly to 1-4 512px tiles`() {
        assertEquals(0, TileGridMath.lodBucketForZoom(1.0f))
        assertEquals(1, TileGridMath.lodBucketForZoom(2.0f))
        assertEquals(-1, TileGridMath.lodBucketForZoom(0.5f))
        assertEquals(512f, TileGridMath.worldTileSize(0), 1e-3f)
        assertEquals(256f, TileGridMath.worldTileSize(1), 1e-3f)

        // Small stroke strictly inside tile (0, 0) at LOD 0 -> hits exactly 1 tile!
        val singleRange = TileGridMath.tileRangeForBounds(BoundingBox(20f, 30f, 180f, 140f), lodBucket = 0)
        assertEquals(1, singleRange.tileCount)

        // Stroke crossing corner (512, 512) -> hits exactly 4 tiles!
        val quadRange = TileGridMath.tileRangeForBounds(BoundingBox(480f, 480f, 540f, 540f), lodBucket = 0)
        assertEquals(4, quadRange.tileCount)
    }

    // =========================================================================
    // ACCEPTANCE CRITERION 5: COMPLETE LASSO TOOL (MOVE / RESIZE / ROTATE / FLIP)
    // =========================================================================
    @Test
    fun `5 LassoSelectionController supports over-40-percent polygon selection, strict handle hit priority, move, scale, rotate, flip and baking`() {
        // Closed square lasso polygon from (0,0) to (200,200)
        val lassoPoly = listOf(
            StrokePoint(0f, 0f, 0.5f, 0f, 0f, 0L),
            StrokePoint(200f, 0f, 0.5f, 0f, 0f, 10L),
            StrokePoint(200f, 200f, 0.5f, 0f, 0f, 20L),
            StrokePoint(0f, 200f, 0.5f, 0f, 0f, 30L),
        )
        val insideStroke = VectorStroke(
            strokeId = "s_in",
            layerId = "lyr_1",
            tool = BrushTool.BALLPOINT_PEN,
            color = "#FFFFFFFF",
            baseWidth = 4f,
            createdAt = 1L,
            bbox = BoundingBox(50f, 50f, 150f, 150f),
            points = listOf(
                StrokePoint(50f, 50f, 0.6f, 0f, 0f, 0L),
                StrokePoint(100f, 100f, 0.6f, 0f, 0f, 10L),
                StrokePoint(150f, 150f, 0.6f, 0f, 0f, 20L),
            ),
        )
        val mostlyOutsideStroke = VectorStroke(
            strokeId = "s_out",
            layerId = "lyr_1",
            tool = BrushTool.BALLPOINT_PEN,
            color = "#FFFFFFFF",
            baseWidth = 4f,
            createdAt = 2L,
            bbox = BoundingBox(180f, 50f, 400f, 50f),
            points = listOf(
                StrokePoint(190f, 50f, 0.6f, 0f, 0f, 0L), // 1 inside
                StrokePoint(260f, 50f, 0.6f, 0f, 0f, 10L), // 2 outside
                StrokePoint(330f, 50f, 0.6f, 0f, 0f, 20L), // 3 outside
                StrokePoint(400f, 50f, 0.6f, 0f, 0f, 30L), // 4 outside -> 25% <= 40%
            ),
        )
        assertTrue(LassoSelectionController.isStrokeInsideLassoPolygon(insideStroke, lassoPoly))
        assertFalse(LassoSelectionController.isStrokeInsideLassoPolygon(mostlyOutsideStroke, lassoPoly))

        val ctrl = LassoSelectionController()
        val selBounds = BoundingBox(50f, 50f, 150f, 150f)
        ctrl.setSelection(selBounds, setOf("s_in"), emptySet(), emptySet())
        assertEquals(LassoState.SELECTED, ctrl.state)

        // Priority 1: Corner handle BR -> SCALING (proportional 2x anchored on TL (50,50))
        val scaleDown = ctrl.onActionDown(150f, 150f, zoom = 1f, density = 1f)
        assertTrue(scaleDown is LassoDownResult.StartedTransform && scaleDown.handle == LassoHandle.CORNER_BR)
        assertEquals(LassoState.SCALING, ctrl.state)
        val scaleT = ctrl.onActionMove(250f, 250f)
        assertEquals(2.0f, scaleT.scaleX, 1e-2f)
        assertEquals(2.0f, scaleT.scaleY, 1e-2f)
        val committedScale = ctrl.onActionUp()
        val scaledStroke = LassoSelectionController.bakeStroke(insideStroke, committedScale)
        assertEquals(8.0f, scaledStroke.baseWidth, 0.05f) // width scaled proportionally 2x!
        assertEquals(250f, scaledStroke.bbox.maxX, 0.5f)

        // Priority 2: Top Rotate handle -> ROTATING with 45°/90° snap
        val currentBounds = ctrl.selectionBounds!!
        val (rotHx, rotHy) = ctrl.rotateHandleWorldPosition(currentBounds, zoom = 1f, density = 1f)
        val rotDown = ctrl.onActionDown(rotHx, rotHy, zoom = 1f, density = 1f)
        assertTrue(rotDown is LassoDownResult.StartedTransform && rotDown.handle == LassoHandle.ROTATE)
        assertEquals(LassoState.ROTATING, ctrl.state)
        // Drag to +90° (right of center, slightly off by 2° -> snaps cleanly to exact 90°!)
        val rotT = ctrl.onActionMove(currentBounds.centerX + 100f, currentBounds.centerY + 3f)
        assertEquals(90f, rotT.rotationDeg, 1e-2f)
        ctrl.onActionUp()

        // Priority 3: Inside selectionBounds -> MOVING with Notebook page clamping
        val bNow = ctrl.selectionBounds!!
        val moveDown = ctrl.onActionDown(bNow.centerX, bNow.centerY, zoom = 1f, density = 1f)
        assertTrue(moveDown is LassoDownResult.StartedTransform && moveDown.state == LassoState.MOVING)
        val pageBounds = BoundingBox(0f, 0f, 300f, 300f)
        val moveT = ctrl.onActionMove(bNow.centerX + 500f, bNow.centerY + 500f, clampPageBounds = pageBounds)
        val movedBounds = moveT.transformBounds(bNow)
        assertTrue("Moved bounds must clamp inside Notebook page maxX", movedBounds.maxX <= pageBounds.maxX + 0.1f)
        assertTrue("Moved bounds must clamp inside Notebook page maxY", movedBounds.maxY <= pageBounds.maxY + 0.1f)
        ctrl.onActionUp()

        // Priority 4: Tap far outside -> Deselected & exits to IDLE
        val outRes = ctrl.onActionDown(-500f, -500f, zoom = 1f, density = 1f)
        assertEquals(LassoDownResult.Deselected, outRes)
        assertEquals(LassoState.IDLE, ctrl.state)

        // Flip Horizontal mirrors points cleanly around selection center
        val flipped = LassoSelectionController.bakeStroke(insideStroke, LassoTransform.flipHorizontal(insideStroke.bbox))
        assertEquals(150f, flipped.points.first().x, 1e-2f)
        assertEquals(50f, flipped.points.last().x, 1e-2f)
    }
}
