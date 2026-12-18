package com.smartnotes.engine.layer

import com.smartnotes.engine.model.BlendModeType
import com.smartnotes.engine.model.CanvasLayer
import com.smartnotes.engine.model.LayerKind
import java.util.UUID

/**
 * Manages the multi-layer stack for Sketch, Drawing, and Notebook workspaces.
 * Supports: Add, Reorder, Rename, Duplicate, Merge Down, Lock, Visibility, Opacity,
 * Blend Modes, Alpha Lock, Clipping Mask (bound to nearest non-clipping layer below),
 * Reference Layer (single active contour source for flood/region fill), and global AI Notes layer.
 */
class LayerStackManager(
    initialLayers: List<CanvasLayer> = listOf(
        CanvasLayer(layerId = "lyr_main", name = "Layer 1", kind = LayerKind.INK, order = 0),
        CanvasLayer(layerId = "lyr_ai_notes", name = "AI Notes", kind = LayerKind.AI_NOTES, order = 1),
    ),
) {
    private val layers = initialLayers.sortedBy { it.order }.toMutableList()
    private var activeLayerId: String = layers.firstOrNull { it.kind == LayerKind.INK }?.layerId
        ?: layers.first().layerId

    fun getLayers(): List<CanvasLayer> = layers.toList()

    fun getActiveLayer(): CanvasLayer =
        layers.first { it.layerId == activeLayerId }

    fun selectLayer(layerId: String): Boolean {
        if (layers.none { it.layerId == layerId }) return false
        activeLayerId = layerId
        return true
    }

    fun addLayer(name: String, kind: LayerKind = LayerKind.INK): CanvasLayer {
        val created = CanvasLayer(
            layerId = "lyr_${UUID.randomUUID().toString().take(8)}",
            name = name,
            kind = kind,
            order = layers.size,
        )
        layers += created
        normalizeOrder()
        if (kind == LayerKind.INK) activeLayerId = created.layerId
        return created
    }

    fun renameLayer(layerId: String, newName: String): Boolean {
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx < 0 || newName.isBlank()) return false
        layers[idx] = layers[idx].copy(name = newName.trim())
        return true
    }

    fun duplicateLayer(layerId: String): CanvasLayer? {
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx < 0) return null
        val src = layers[idx]
        val copy = src.copy(
            layerId = "lyr_${UUID.randomUUID().toString().take(8)}",
            name = "${src.name} Copy",
            isReferenceLayer = false,
        )
        layers.add(idx + 1, copy)
        normalizeOrder()
        activeLayerId = copy.layerId
        return copy
    }

    fun deleteLayer(layerId: String): Boolean {
        if (layers.size <= 1) return false
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx < 0) return false
        layers.removeAt(idx)
        normalizeOrder()
        if (activeLayerId == layerId) {
            activeLayerId = layers.first().layerId
        }
        return true
    }

    fun reorderLayer(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex !in layers.indices || toIndex !in layers.indices || fromIndex == toIndex) {
            return false
        }
        val moved = layers.removeAt(fromIndex)
        layers.add(toIndex, moved)
        normalizeOrder()
        return true
    }

    /**
     * Merges [topLayerId] into the layer immediately beneath it.
     * Returns Pair(sourceTopLayerId, targetBottomLayerId) so callers can reassign strokes atomically.
     */
    fun mergeDown(topLayerId: String): Pair<String, String>? {
        val idx = layers.indexOfFirst { it.layerId == topLayerId }
        if (idx <= 0) return null
        val top = layers[idx]
        val bottom = layers[idx - 1]
        if (top.locked || bottom.locked) return null
        if (top.kind != LayerKind.INK || bottom.kind != LayerKind.INK) return null

        layers.removeAt(idx)
        normalizeOrder()
        if (activeLayerId == topLayerId) {
            activeLayerId = bottom.layerId
        }
        return top.layerId to bottom.layerId
    }

    fun setVisibility(layerId: String, visible: Boolean): Boolean = update(layerId) {
        it.copy(visible = visible)
    }

    fun setLocked(layerId: String, locked: Boolean): Boolean = update(layerId) {
        it.copy(locked = locked)
    }

    fun setOpacity(layerId: String, opacity: Float): Boolean = update(layerId) {
        it.copy(opacity = opacity.coerceIn(0f, 1f))
    }

    fun setBlendMode(layerId: String, blendMode: BlendModeType): Boolean = update(layerId) {
        it.copy(blendMode = blendMode)
    }

    fun setAlphaLock(layerId: String, enabled: Boolean): Boolean = update(layerId) {
        it.copy(alphaLock = enabled)
    }

    fun setClippingMask(layerId: String, enabled: Boolean): Boolean {
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx <= 0 && enabled) return false // Bottom-most layer cannot clip to anything below
        return update(layerId) { it.copy(clippingMask = enabled) }
    }

    /**
     * Resolves the base mask layer for a clipping-mask layer (the closest non-clipping layer below it).
     */
    fun resolveClippingBaseLayer(layerId: String): CanvasLayer? {
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx <= 0 || !layers[idx].clippingMask) return null
        for (i in idx - 1 downTo 0) {
            if (!layers[i].clippingMask) return layers[i]
        }
        return null
    }

    /**
     * Marks a single layer as the Reference Layer (used for automatic contour-guided color fill).
     */
    fun setReferenceLayer(layerId: String?): Boolean {
        if (layerId != null && layers.none { it.layerId == layerId }) return false
        for (i in layers.indices) {
            layers[i] = layers[i].copy(isReferenceLayer = layers[i].layerId == layerId)
        }
        return true
    }

    fun getReferenceLayer(): CanvasLayer? = layers.firstOrNull { it.isReferenceLayer }

    fun canDrawOnActiveLayer(): Boolean {
        val active = getActiveLayer()
        return active.visible && !active.locked
    }

    private fun update(layerId: String, transform: (CanvasLayer) -> CanvasLayer): Boolean {
        val idx = layers.indexOfFirst { it.layerId == layerId }
        if (idx < 0) return false
        layers[idx] = transform(layers[idx])
        return true
    }

    private fun normalizeOrder() {
        for (i in layers.indices) {
            layers[i] = layers[i].copy(order = i)
        }
    }
}
