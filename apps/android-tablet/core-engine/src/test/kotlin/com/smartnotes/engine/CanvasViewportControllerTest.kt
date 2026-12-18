package com.smartnotes.engine

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.spatial.CanvasViewportController
import com.smartnotes.engine.spatial.ViewportConstraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasViewportControllerTest {

    @Test
    fun focalPointPinchZoomKeepsWorldPointLockedUnderFingers() {
        val ctrl = CanvasViewportController(
            initialViewport = CameraViewport(offsetX = 100f, offsetY = 50f, zoom = 1.0f),
            constraints = ViewportConstraints.forMode(DocumentMode.SKETCH),
        )
        val focalX = 520f
        val focalY = 340f
        val (worldBeforeX, worldBeforeY) = ctrl.screenToWorld(focalX, focalY)

        ctrl.zoomAround(scaleFactor = 2.5f, focalScreenX = focalX, focalScreenY = focalY)

        val (worldAfterX, worldAfterY) = ctrl.screenToWorld(focalX, focalY)
        assertEquals(worldBeforeX, worldAfterX, 1e-3f)
        assertEquals(worldBeforeY, worldAfterY, 1e-3f)
        assertEquals(2.5f, ctrl.viewport.zoom, 1e-3f)
    }

    @Test
    fun enforcesZoomBoundsPerWorkspaceModeAndSmoothFlingInertia() {
        val endless = CanvasViewportController(constraints = ViewportConstraints.forMode(DocumentMode.SKETCH))
        endless.zoomAround(0.01f, 0f, 0f)
        assertEquals(0.08f, endless.viewport.zoom, 1e-4f)
        endless.zoomAround(500f, 0f, 0f)
        assertEquals(12.0f, endless.viewport.zoom, 1e-4f)

        val notebook = CanvasViewportController(constraints = ViewportConstraints.forMode(DocumentMode.NOTEBOOK))
        notebook.zoomAround(0.01f, 0f, 0f)
        assertEquals(0.5f, notebook.viewport.zoom, 1e-4f)
        notebook.zoomAround(500f, 0f, 0f)
        assertEquals(6.0f, notebook.viewport.zoom, 1e-4f)

        // Fling moves camera smoothly and decays to rest
        endless.startFling(1000f, -500f)
        val x0 = endless.viewport.offsetX
        assertTrue(endless.stepFling(0.016f))
        assertTrue(endless.viewport.offsetX > x0)
    }

    @Test
    fun minimapJumpCentersClickedWorldCoordinate() {
        val ctrl = CanvasViewportController(initialViewport = CameraViewport(0f, 0f, 2.0f))
        val worldBounds = BoundingBox(-1000f, -1000f, 1000f, 1000f)
        ctrl.jumpToMinimapNormalized(0.75f, 0.25f, worldBounds, viewportWidthPx = 1000f, viewportHeightPx = 600f)
        // Normalized (0.75, 0.25) in [-1000..1000] = world (500, -500) -> should project to screen center (500, 300)
        val (sx, sy) = ctrl.worldToScreen(500f, -500f)
        assertEquals(500f, sx, 1e-2f)
        assertEquals(300f, sy, 1e-2f)
    }
}
