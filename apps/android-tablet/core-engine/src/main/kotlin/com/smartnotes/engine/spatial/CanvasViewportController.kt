package com.smartnotes.engine.spatial

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.DocumentMode
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Unified Viewport & Camera Transform Engine shared across Notebook, Sketch, and Drawing modes.
 *
 * Guarantees exact 1:1 synchronization between screen coordinates and world coordinates for:
 * 1. Background (Notebook pages, PDFs, dynamic grids)
 * 2. Dry Ink (R-Tree culled strokes)
 * 3. Wet Ink (live stroke preview / Jetpack Ink)
 * 4. Overlays (Lasso, Images, Portals, AI Notes)
 */
data class ViewportConstraints(
    val minZoom: Float,
    val maxZoom: Float,
    val allowRotation: Boolean = false,
) {
    companion object {
        fun forMode(mode: DocumentMode, allowRotation: Boolean = false): ViewportConstraints =
            when (mode) {
                DocumentMode.NOTEBOOK -> ViewportConstraints(minZoom = 0.5f, maxZoom = 6.0f, allowRotation = allowRotation)
                DocumentMode.SKETCH, DocumentMode.DRAWING -> ViewportConstraints(minZoom = 0.08f, maxZoom = 12.0f, allowRotation = allowRotation)
            }
    }
}

class CanvasViewportController(
    initialViewport: CameraViewport = CameraViewport(),
    var constraints: ViewportConstraints = ViewportConstraints.forMode(DocumentMode.SKETCH),
) {
    var viewport: CameraViewport = initialViewport
        private set

    var rotationDegrees: Float = 0f
        private set

    // Fling inertia velocity in screen px/sec
    var velocityX: Float = 0f
        private set
    var velocityY: Float = 0f
        private set

    fun setViewport(next: CameraViewport) {
        val safeZoom = if (next.zoom.isFinite()) next.zoom.coerceIn(constraints.minZoom, constraints.maxZoom) else 1.0f
        val safeX = if (next.offsetX.isFinite()) next.offsetX else 0f
        val safeY = if (next.offsetY.isFinite()) next.offsetY else 0f
        viewport = CameraViewport(offsetX = safeX, offsetY = safeY, zoom = safeZoom)
        stopFling()
    }

    fun updateConstraints(next: ViewportConstraints) {
        constraints = next
        val safeZoom = if (viewport.zoom.isFinite()) viewport.zoom.coerceIn(next.minZoom, next.maxZoom) else 1.0f
        viewport = viewport.copy(zoom = safeZoom)
        if (!next.allowRotation) rotationDegrees = 0f
    }

    fun panBy(deltaScreenX: Float, deltaScreenY: Float): CameraViewport {
        if (!deltaScreenX.isFinite() || !deltaScreenY.isFinite()) return viewport
        viewport = viewport.copy(
            offsetX = viewport.offsetX + deltaScreenX,
            offsetY = viewport.offsetY + deltaScreenY,
        )
        return viewport
    }

    fun zoomAround(
        scaleFactor: Float,
        focalScreenX: Float,
        focalScreenY: Float,
        panDeltaX: Float = 0f,
        panDeltaY: Float = 0f,
        deltaRotationDeg: Float = 0f,
    ): CameraViewport {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return viewport
        val oldZoom = viewport.zoom.takeIf { it.isFinite() && it > 0f } ?: 1.0f
        val newZoom = (oldZoom * scaleFactor).coerceIn(constraints.minZoom, constraints.maxZoom)
        val actualFactor = newZoom / oldZoom

        val newOffsetX = focalScreenX - (focalScreenX - viewport.offsetX) * actualFactor +
            (if (panDeltaX.isFinite()) panDeltaX else 0f)
        val newOffsetY = focalScreenY - (focalScreenY - viewport.offsetY) * actualFactor +
            (if (panDeltaY.isFinite()) panDeltaY else 0f)

        if (constraints.allowRotation && deltaRotationDeg.isFinite()) {
            rotationDegrees = (rotationDegrees + deltaRotationDeg) % 360f
        }

        viewport = CameraViewport(
            offsetX = newOffsetX,
            offsetY = newOffsetY,
            zoom = newZoom,
        )
        return viewport
    }

    fun zoomInStep(viewportWidthPx: Float, viewportHeightPx: Float): CameraViewport =
        zoomAround(1.25f, viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)

    fun zoomOutStep(viewportWidthPx: Float, viewportHeightPx: Float): CameraViewport =
        zoomAround(0.8f, viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)

    fun resetTo100Percent(
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        worldCenterX: Float = 0f,
        worldCenterY: Float = 0f,
    ): CameraViewport {
        stopFling()
        rotationDegrees = 0f
        viewport = CameraViewport(
            offsetX = viewportWidthPx * 0.5f - worldCenterX,
            offsetY = viewportHeightPx * 0.5f - worldCenterY,
            zoom = 1.0f,
        )
        return viewport
    }

    fun fitWorldBounds(
        bounds: BoundingBox,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        paddingRatio: Float = 0.08f,
    ): CameraViewport {
        stopFling()
        val usableW = (viewportWidthPx * (1f - 2f * paddingRatio)).coerceAtLeast(1f)
        val usableH = (viewportHeightPx * (1f - 2f * paddingRatio)).coerceAtLeast(1f)
        val zoom = min(
            usableW / bounds.width.coerceAtLeast(1f),
            usableH / bounds.height.coerceAtLeast(1f),
        ).coerceIn(constraints.minZoom, constraints.maxZoom)

        val offsetX = viewportWidthPx * 0.5f - bounds.centerX * zoom
        val offsetY = viewportHeightPx * 0.5f - bounds.centerY * zoom
        viewport = CameraViewport(offsetX = offsetX, offsetY = offsetY, zoom = zoom)
        return viewport
    }

    /**
     * Converts screen coordinates to world coordinates, matching Canvas draw transform 1:1.
     */
    fun screenToWorld(screenX: Float, screenY: Float): Pair<Float, Float> {
        if (rotationDegrees == 0f) {
            return viewport.screenToWorld(screenX, screenY)
        }
        val dx = screenX - viewport.offsetX
        val dy = screenY - viewport.offsetY
        val rad = Math.toRadians(-rotationDegrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val rx = (dx * c - dy * s) / viewport.zoom
        val ry = (dx * s + dy * c) / viewport.zoom
        return rx to ry
    }

    fun worldToScreen(worldX: Float, worldY: Float): Pair<Float, Float> {
        if (rotationDegrees == 0f) {
            return viewport.worldToScreen(worldX, worldY)
        }
        val rad = Math.toRadians(rotationDegrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val sx = (worldX * c - worldY * s) * viewport.zoom + viewport.offsetX
        val sy = (worldX * s + worldY * c) * viewport.zoom + viewport.offsetY
        return sx to sy
    }

    fun startFling(vxPxPerSec: Float, vyPxPerSec: Float) {
        velocityX = vxPxPerSec.coerceIn(-6000f, 6000f)
        velocityY = vyPxPerSec.coerceIn(-6000f, 6000f)
    }

    fun stopFling() {
        velocityX = 0f
        velocityY = 0f
    }

    /**
     * Advances smooth fling inertia by [dtSeconds]. Returns true while still animating.
     */
    fun stepFling(dtSeconds: Float): Boolean {
        val speed = hypot(velocityX, velocityY)
        if (speed < 25f) {
            stopFling()
            return false
        }
        panBy(velocityX * dtSeconds, velocityY * dtSeconds)
        // Smooth exponential friction (feels native at 120Hz)
        val decay = Math.pow(0.015, dtSeconds.toDouble()).toFloat()
        velocityX *= decay
        velocityY *= decay
        return true
    }

    /**
     * Pans camera to center on a normalized [0..1] point clicked/dragged inside the Endless Canvas Minimap.
     */
    fun jumpToMinimapNormalized(
        normX: Float,
        normY: Float,
        minimapWorldBounds: BoundingBox,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
    ): CameraViewport {
        stopFling()
        val worldX = minimapWorldBounds.minX + normX.coerceIn(0f, 1f) * minimapWorldBounds.width
        val worldY = minimapWorldBounds.minY + normY.coerceIn(0f, 1f) * minimapWorldBounds.height
        viewport = viewport.copy(
            offsetX = viewportWidthPx * 0.5f - worldX * viewport.zoom,
            offsetY = viewportHeightPx * 0.5f - worldY * viewport.zoom,
        )
        return viewport
    }
}
