package com.smartnotes.engine.spatial

import com.smartnotes.engine.model.BoundingBox
import kotlin.math.max
import kotlin.math.min

/**
 * Spatial entry indexed inside the R-Tree (typically a stroke ID or cluster ID + world AABB).
 */
data class SpatialEntry<T>(
    val id: String,
    val bounds: BoundingBox,
    val payload: T,
)

/**
 * Balanced 2D R-Tree for Endless Canvas viewport culling and fast hit-testing
 * across tens of thousands of parametric strokes.
 */
class SpatialRTree<T>(
    private val maxEntries: Int = 16,
    private val minEntries: Int = 4,
) {
    private sealed class Node<T> {
        abstract var bounds: BoundingBox

        class Leaf<T>(
            val entries: MutableList<SpatialEntry<T>> = mutableListOf(),
            override var bounds: BoundingBox = EMPTY_BOX,
        ) : Node<T>()

        class Branch<T>(
            val children: MutableList<Node<T>> = mutableListOf(),
            override var bounds: BoundingBox = EMPTY_BOX,
        ) : Node<T>()
    }

    private var root: Node<T> = Node.Leaf()
    private val idToBounds = HashMap<String, BoundingBox>()

    val size: Int get() = idToBounds.size

    fun contentBounds(): BoundingBox? = if (size == 0) null else root.bounds

    fun clear() {
        root = Node.Leaf()
        idToBounds.clear()
    }

    fun insert(entry: SpatialEntry<T>) {
        if (idToBounds.containsKey(entry.id)) {
            remove(entry.id)
        }
        idToBounds[entry.id] = entry.bounds
        val splitNode = insertInternal(root, entry)
        if (splitNode != null) {
            val newRoot = Node.Branch<T>()
            newRoot.children += root
            newRoot.children += splitNode
            recomputeBounds(newRoot)
            root = newRoot
        }
    }

    fun remove(id: String): Boolean {
        val targetBounds = idToBounds.remove(id) ?: return false
        val removed = removeInternal(root, id, targetBounds)
        if (removed) {
            val currentRoot = root
            if (currentRoot is Node.Branch && currentRoot.children.size == 1) {
                root = currentRoot.children.first()
            } else {
                recomputeBounds(currentRoot)
            }
        }
        return removed
    }

    /**
     * Viewport culling query: returns all entries whose bounding box intersects [queryBox].
     */
    fun query(queryBox: BoundingBox): List<SpatialEntry<T>> {
        if (size == 0 || !root.bounds.intersects(queryBox)) return emptyList()
        val result = ArrayList<SpatialEntry<T>>(64)
        queryInternal(root, queryBox, result)
        return result
    }

    /**
     * Point hit-test with radius (used by Whole-Stroke Eraser, Audio Sync tap, and Lasso).
     */
    fun queryPoint(x: Float, y: Float, radius: Float = 8f): List<SpatialEntry<T>> {
        val box = BoundingBox(x - radius, y - radius, x + radius, y + radius)
        return query(box)
    }

    private fun queryInternal(
        node: Node<T>,
        queryBox: BoundingBox,
        out: MutableList<SpatialEntry<T>>,
    ) {
        if (!node.bounds.intersects(queryBox)) return
        when (node) {
            is Node.Leaf -> {
                for (entry in node.entries) {
                    if (entry.bounds.intersects(queryBox)) {
                        out += entry
                    }
                }
            }
            is Node.Branch -> {
                for (child in node.children) {
                    if (child.bounds.intersects(queryBox)) {
                        queryInternal(child, queryBox, out)
                    }
                }
            }
        }
    }

    private fun insertInternal(node: Node<T>, entry: SpatialEntry<T>): Node<T>? {
        return when (node) {
            is Node.Leaf -> {
                node.entries += entry
                recomputeBounds(node)
                if (node.entries.size > maxEntries) splitLeaf(node) else null
            }
            is Node.Branch -> {
                val bestChild = chooseSubtree(node, entry.bounds)
                val splitChild = insertInternal(bestChild, entry)
                if (splitChild != null) {
                    node.children += splitChild
                }
                recomputeBounds(node)
                if (node.children.size > maxEntries) splitBranch(node) else null
            }
        }
    }

    private fun removeInternal(node: Node<T>, id: String, targetBounds: BoundingBox): Boolean {
        if (!node.bounds.intersects(targetBounds)) return false
        return when (node) {
            is Node.Leaf -> {
                val idx = node.entries.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    node.entries.removeAt(idx)
                    recomputeBounds(node)
                    true
                } else {
                    false
                }
            }
            is Node.Branch -> {
                for (i in node.children.indices) {
                    val child = node.children[i]
                    if (removeInternal(child, id, targetBounds)) {
                        val isEmptyChild = when (child) {
                            is Node.Leaf -> child.entries.isEmpty()
                            is Node.Branch -> child.children.isEmpty()
                        }
                        if (isEmptyChild) {
                            node.children.removeAt(i)
                        }
                        recomputeBounds(node)
                        return true
                    }
                }
                false
            }
        }
    }

    private fun chooseSubtree(branch: Node.Branch<T>, entryBounds: BoundingBox): Node<T> {
        var best = branch.children.first()
        var bestEnlargement = Float.POSITIVE_INFINITY
        var bestArea = Float.POSITIVE_INFINITY

        for (child in branch.children) {
            val childArea = child.bounds.area
            val enlargedArea = child.bounds.union(entryBounds).area
            val enlargement = enlargedArea - childArea
            if (enlargement < bestEnlargement || (enlargement == bestEnlargement && childArea < bestArea)) {
                bestEnlargement = enlargement
                bestArea = childArea
                best = child
            }
        }
        return best
    }

    private fun splitLeaf(leaf: Node.Leaf<T>): Node.Leaf<T> {
        val sortByX = leaf.bounds.width >= leaf.bounds.height
        leaf.entries.sortBy { if (sortByX) it.bounds.centerX else it.bounds.centerY }
        val splitIndex = max(minEntries, leaf.entries.size / 2)
        val rightEntries = ArrayList(leaf.entries.subList(splitIndex, leaf.entries.size))
        leaf.entries.subList(splitIndex, leaf.entries.size).clear()

        val sibling = Node.Leaf(entries = rightEntries)
        recomputeBounds(leaf)
        recomputeBounds(sibling)
        return sibling
    }

    private fun splitBranch(branch: Node.Branch<T>): Node.Branch<T> {
        val sortByX = branch.bounds.width >= branch.bounds.height
        branch.children.sortBy { if (sortByX) it.bounds.centerX else it.bounds.centerY }
        val splitIndex = max(minEntries, branch.children.size / 2)
        val rightChildren = ArrayList(branch.children.subList(splitIndex, branch.children.size))
        branch.children.subList(splitIndex, branch.children.size).clear()

        val sibling = Node.Branch(children = rightChildren)
        recomputeBounds(branch)
        recomputeBounds(sibling)
        return sibling
    }

    private fun recomputeBounds(node: Node<T>) {
        when (node) {
            is Node.Leaf -> {
                if (node.entries.isEmpty()) {
                    node.bounds = EMPTY_BOX
                    return
                }
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                for (e in node.entries) {
                    minX = min(minX, e.bounds.minX)
                    minY = min(minY, e.bounds.minY)
                    maxX = max(maxX, e.bounds.maxX)
                    maxY = max(maxY, e.bounds.maxY)
                }
                node.bounds = BoundingBox(minX, minY, maxX, maxY)
            }
            is Node.Branch -> {
                if (node.children.isEmpty()) {
                    node.bounds = EMPTY_BOX
                    return
                }
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                for (c in node.children) {
                    if (c.bounds === EMPTY_BOX) continue
                    minX = min(minX, c.bounds.minX)
                    minY = min(minY, c.bounds.minY)
                    maxX = max(maxX, c.bounds.maxX)
                    maxY = max(maxY, c.bounds.maxY)
                }
                node.bounds = if (minX.isFinite()) BoundingBox(minX, minY, maxX, maxY) else EMPTY_BOX
            }
        }
    }

    companion object {
        private val EMPTY_BOX = BoundingBox(0f, 0f, 0f, 0f)
    }
}
