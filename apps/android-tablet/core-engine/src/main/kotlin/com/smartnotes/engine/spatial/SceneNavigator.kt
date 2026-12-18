package com.smartnotes.engine.spatial

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.CameraViewport
import com.smartnotes.engine.model.CanvasScene
import java.util.UUID
import kotlin.math.min

/**
 * Manages Endless Canvas Scenes (named viewport bookmarks) and sequential Presentation Mode,
 * plus coordinate transforms for the discreet corner Minimap.
 */
class SceneNavigator(
    initialScenes: List<CanvasScene> = emptyList(),
) {
    private val scenes = initialScenes.sortedBy { it.sortOrder }.toMutableList()
    private var activePresentationIndex: Int = -1

    fun getScenes(): List<CanvasScene> = scenes.toList()

    fun addScene(name: String, bounds: BoundingBox): CanvasScene {
        val scene = CanvasScene(
            id = "scn_${UUID.randomUUID().toString().take(8)}",
            name = name.trim().ifEmpty { "Scene ${scenes.size + 1}" },
            sortOrder = scenes.size,
            x = bounds.minX,
            y = bounds.minY,
            width = bounds.width.coerceAtLeast(100f),
            height = bounds.height.coerceAtLeast(100f),
        )
        scenes += scene
        return scene
    }

    fun removeScene(sceneId: String): Boolean {
        val removed = scenes.removeAll { it.id == sceneId }
        if (removed) {
            for (i in scenes.indices) {
                scenes[i] = scenes[i].copy(sortOrder = i)
            }
            if (activePresentationIndex >= scenes.size) {
                activePresentationIndex = scenes.lastIndex
            }
        }
        return removed
    }

    /**
     * Computes the exact CameraViewport needed to smoothly frame [scene] inside the tablet viewport.
     */
    fun computeViewportForScene(
        scene: CanvasScene,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        paddingRatio: Float = 0.08f,
    ): CameraViewport {
        val usableW = viewportWidthPx * (1f - 2f * paddingRatio)
        val usableH = viewportHeightPx * (1f - 2f * paddingRatio)
        val zoom = min(usableW / scene.width, usableH / scene.height).coerceIn(0.1f, 8.0f)
        val centerX = scene.x + scene.width * 0.5f
        val centerY = scene.y + scene.height * 0.5f
        val offsetX = viewportWidthPx * 0.5f - centerX * zoom
        val offsetY = viewportHeightPx * 0.5f - centerY * zoom
        return CameraViewport(offsetX = offsetX, offsetY = offsetY, zoom = zoom)
    }

    fun startPresentation(): CanvasScene? {
        if (scenes.isEmpty()) return null
        activePresentationIndex = 0
        return scenes[0]
    }

    fun nextScene(): CanvasScene? {
        if (scenes.isEmpty()) return null
        activePresentationIndex = (activePresentationIndex + 1) % scenes.size
        return scenes[activePresentationIndex]
    }

    fun previousScene(): CanvasScene? {
        if (scenes.isEmpty()) return null
        activePresentationIndex = if (activePresentationIndex <= 0) scenes.lastIndex else activePresentationIndex - 1
        return scenes[activePresentationIndex]
    }

    fun currentPresentationIndex(): Int = activePresentationIndex
}

/**
 * Computes normalized Minimap rectangles [0..1] for the world content and current camera viewport.
 */
data class MinimapProjection(
    val worldBounds: BoundingBox,
    val viewportNormalizedRect: BoundingBox,
)

object MinimapCalculator {
    fun calculate(
        contentBounds: BoundingBox?,
        visibleViewportWorld: BoundingBox,
    ): MinimapProjection {
        val combined = (contentBounds?.union(visibleViewportWorld) ?: visibleViewportWorld)
            .expandBy(200f)
        val w = combined.width.coerceAtLeast(1f)
        val h = combined.height.coerceAtLeast(1f)

        val normRect = BoundingBox(
            minX = ((visibleViewportWorld.minX - combined.minX) / w).coerceIn(0f, 1f),
            minY = ((visibleViewportWorld.minY - combined.minY) / h).coerceIn(0f, 1f),
            maxX = ((visibleViewportWorld.maxX - combined.minX) / w).coerceIn(0f, 1f),
            maxY = ((visibleViewportWorld.maxY - combined.minY) / h).coerceIn(0f, 1f),
        )
        return MinimapProjection(worldBounds = combined, viewportNormalizedRect = normRect)
    }
}
