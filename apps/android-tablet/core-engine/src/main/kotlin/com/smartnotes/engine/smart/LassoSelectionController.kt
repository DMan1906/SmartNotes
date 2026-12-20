package com.smartnotes.engine.smart

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.StrokePoint
import com.smartnotes.engine.model.VectorStroke
import com.smartnotes.engine.notebook.NotebookPageLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class LassoState {
    IDLE,
    DRAWING_LOOP,
    SELECTED,
    MOVING,
    SCALING,
    ROTATING,
}

enum class LassoHandle {
    CORNER_TL,
    CORNER_TR,
    CORNER_BR,
    CORNER_BL,
    EDGE_TOP,
    EDGE_RIGHT,
    EDGE_BOTTOM,
    EDGE_LEFT,
    ROTATE,
}

/**
 * Affine transform applied live during Lasso drag (at 120Hz via Matrix) and baked atomically on ACTION_UP.
 * Order matches Android Matrix post-concatenation:
 *   translate(-pivot) -> scale(scaleX, scaleY) -> rotate(rotationDeg) -> translate(pivot + translate)
 */
data class LassoTransform(
    val translateX: Float = 0f,
    val translateY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val rotationDeg: Float = 0f,
) {
    val isIdentity: Boolean
        get() = abs(translateX) < 1e-3f &&
            abs(translateY) < 1e-3f &&
            abs(scaleX - 1f) < 1e-3f &&
            abs(scaleY - 1f) < 1e-3f &&
            abs(rotationDeg) < 1e-2f

    val uniformWidthScale: Float
        get() = ((abs(scaleX) + abs(scaleY)) * 0.5f).coerceIn(0.15f, 10.0f)

    fun transformPoint(x: Float, y: Float): Pair<Float, Float> {
        val sx = (x - pivotX) * scaleX
        val sy = (y - pivotY) * scaleY
        val rad = rotationDeg * (PI / 180.0)
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val rx = sx * c - sy * s
        val ry = sx * s + sy * c
        return (rx + pivotX + translateX) to (ry + pivotY + translateY)
    }

    fun transformBounds(bounds: BoundingBox): BoundingBox {
        val corners = listOf(
            transformPoint(bounds.minX, bounds.minY),
            transformPoint(bounds.maxX, bounds.minY),
            transformPoint(bounds.maxX, bounds.maxY),
            transformPoint(bounds.minX, bounds.maxY),
        )
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for ((cx, cy) in corners) {
            if (cx < minX) minX = cx
            if (cy < minY) minY = cy
            if (cx > maxX) maxX = cx
            if (cy > maxY) maxY = cy
        }
        return BoundingBox(minX, minY, maxX, maxY)
    }

    companion object {
        val IDENTITY = LassoTransform()

        fun flipHorizontal(bounds: BoundingBox): LassoTransform = LassoTransform(
            scaleX = -1f,
            scaleY = 1f,
            pivotX = bounds.centerX,
            pivotY = bounds.centerY,
        )

        fun flipVertical(bounds: BoundingBox): LassoTransform = LassoTransform(
            scaleX = 1f,
            scaleY = -1f,
            pivotX = bounds.centerX,
            pivotY = bounds.centerY,
        )
    }
}

sealed interface LassoDownResult {
    data object StartNewLoop : LassoDownResult
    data class StartedTransform(val state: LassoState, val handle: LassoHandle?) : LassoDownResult
    data object Deselected : LassoDownResult
}

/**
 * Industry-standard Lasso Selection & Transform State Machine (GoodNotes / Notability model).
 *
 * - Polygon containment (>40% of points inside the drawn Lasso loop).
 * - Strict hit-test priority when `SELECTED` with generous `24.dp` screen handle hit targets:
 *   1. 4 Corner handles (proportional resize anchored on opposite corner) + 4 Edge handles (X/Y resize)
 *   2. Top Rotate handle (with optional snap at 0°/45°/90° ±4°)
 *   3. Inside `selectionBounds` -> smooth drag `MOVING` (with optional Notebook `pageBounds` clamping)
 *   4. Outside `selectionBounds` -> confirm & deselect (`IDLE`)
 */
class LassoSelectionController(
    val handleHitRadiusDp: Float = 28f,
    val rotateHandleOffsetDp: Float = 34f,
    val rotateSnapToleranceDeg: Float = 4f,
) {
    var state: LassoState = LassoState.IDLE
        private set

    var selectionBounds: BoundingBox? = null
        private set

    var selectedStrokeIds: Set<String> = emptySet()
        private set

    var selectedLabelIds: Set<String> = emptySet()
        private set

    var selectedAiCardIds: Set<String> = emptySet()
        private set

    var activeHandle: LassoHandle? = null
        private set

    var liveTransform: LassoTransform = LassoTransform.IDENTITY
        private set

    private var dragStartWorldX: Float = 0f
    private var dragStartWorldY: Float = 0f
    private var anchorWorldX: Float = 0f
    private var anchorWorldY: Float = 0f
    private var rotateStartAngleDeg: Float = 0f

    val hasSelection: Boolean
        get() = selectedStrokeIds.isNotEmpty() || selectedLabelIds.isNotEmpty() || selectedAiCardIds.isNotEmpty()

    val isTransforming: Boolean
        get() = state == LassoState.MOVING || state == LassoState.SCALING || state == LassoState.ROTATING

    fun clearSelection() {
        state = LassoState.IDLE
        selectionBounds = null
        selectedStrokeIds = emptySet()
        selectedLabelIds = emptySet()
        selectedAiCardIds = emptySet()
        activeHandle = null
        liveTransform = LassoTransform.IDENTITY
    }

    /**
     * Synchronizes selection from external actions (e.g. Duplicate auto-selecting the new copy, or Clear).
     */
    fun setSelection(
        bounds: BoundingBox?,
        strokeIds: Set<String>,
        labelIds: Set<String>,
        aiCardIds: Set<String>,
    ) {
        selectedStrokeIds = strokeIds
        selectedLabelIds = labelIds
        selectedAiCardIds = aiCardIds
        selectionBounds = bounds
        activeHandle = null
        liveTransform = LassoTransform.IDENTITY
        state = if (bounds != null && hasSelection) LassoState.SELECTED else LassoState.IDLE
    }

    fun rotateHandleWorldPosition(bounds: BoundingBox, zoom: Float, density: Float): Pair<Float, Float> {
        val invZ = 1f / zoom.coerceAtLeast(0.12f)
        val stemWorld = (rotateHandleOffsetDp * density) * invZ
        return bounds.centerX to (bounds.minY - stemWorld)
    }

    fun handleWorldPositions(bounds: BoundingBox, zoom: Float, density: Float): Map<LassoHandle, Pair<Float, Float>> = mapOf(
        LassoHandle.CORNER_TL to (bounds.minX to bounds.minY),
        LassoHandle.CORNER_TR to (bounds.maxX to bounds.minY),
        LassoHandle.CORNER_BR to (bounds.maxX to bounds.maxY),
        LassoHandle.CORNER_BL to (bounds.minX to bounds.maxY),
        LassoHandle.EDGE_TOP to (bounds.centerX to bounds.minY),
        LassoHandle.EDGE_RIGHT to (bounds.maxX to bounds.centerY),
        LassoHandle.EDGE_BOTTOM to (bounds.centerX to bounds.maxY),
        LassoHandle.EDGE_LEFT to (bounds.minX to bounds.centerY),
        LassoHandle.ROTATE to rotateHandleWorldPosition(bounds, zoom, density),
    )

    /**
     * Strict hit-test priority on ACTION_DOWN in world coordinates:
     * 1. Corner & edge resize handles (`24.dp` screen hit radius) -> SCALING
     * 2. Top rotation handle (`24.dp` screen hit radius) -> ROTATING
     * 3. Inside `selectionBounds` -> MOVING
     * 4. Outside `selectionBounds` -> Deselected (`IDLE`)
     */
    fun onActionDown(
        worldX: Float,
        worldY: Float,
        zoom: Float,
        density: Float,
    ): LassoDownResult {
        val bounds = selectionBounds
        if (state != LassoState.SELECTED || bounds == null || !hasSelection) {
            state = LassoState.DRAWING_LOOP
            liveTransform = LassoTransform.IDENTITY
            return LassoDownResult.StartNewLoop
        }

        val hitRadiusWorld = (handleHitRadiusDp * density) / zoom.coerceAtLeast(0.12f)
        val handles = handleWorldPositions(bounds, zoom, density)

        // Priority 1: Corner & Edge resize handles (choose closest handle within 24dp radius)
        var bestScaleHandle: LassoHandle? = null
        var bestScaleDist = hitRadiusWorld
        val scaleOrder = listOf(
            LassoHandle.CORNER_TL, LassoHandle.CORNER_TR, LassoHandle.CORNER_BR, LassoHandle.CORNER_BL,
            LassoHandle.EDGE_TOP, LassoHandle.EDGE_RIGHT, LassoHandle.EDGE_BOTTOM, LassoHandle.EDGE_LEFT,
        )
        for (h in scaleOrder) {
            val (hx, hy) = handles.getValue(h)
            val d = hypot(worldX - hx, worldY - hy)
            if (d <= bestScaleDist) {
                bestScaleDist = d
                bestScaleHandle = h
            }
        }
        if (bestScaleHandle != null) {
            state = LassoState.SCALING
            activeHandle = bestScaleHandle
            dragStartWorldX = worldX
            dragStartWorldY = worldY
            val (ax, ay) = oppositeAnchorFor(bestScaleHandle, bounds)
            anchorWorldX = ax
            anchorWorldY = ay
            liveTransform = LassoTransform(pivotX = ax, pivotY = ay)
            return LassoDownResult.StartedTransform(state, bestScaleHandle)
        }

        // Priority 2: Top Rotate handle
        val (rx, ry) = handles.getValue(LassoHandle.ROTATE)
        if (hypot(worldX - rx, worldY - ry) <= hitRadiusWorld) {
            state = LassoState.ROTATING
            activeHandle = LassoHandle.ROTATE
            anchorWorldX = bounds.centerX
            anchorWorldY = bounds.centerY
            dragStartWorldX = worldX
            dragStartWorldY = worldY
            rotateStartAngleDeg = Math.toDegrees(
                atan2((worldY - bounds.centerY).toDouble(), (worldX - bounds.centerX).toDouble()),
            ).toFloat()
            liveTransform = LassoTransform(pivotX = bounds.centerX, pivotY = bounds.centerY)
            return LassoDownResult.StartedTransform(state, LassoHandle.ROTATE)
        }

        // Priority 3: Anywhere inside selectionBounds -> MOVING
        val pad = (6f * density) / zoom.coerceAtLeast(0.2f)
        if (bounds.expandBy(pad).contains(worldX, worldY)) {
            state = LassoState.MOVING
            activeHandle = null
            dragStartWorldX = worldX
            dragStartWorldY = worldY
            anchorWorldX = bounds.centerX
            anchorWorldY = bounds.centerY
            liveTransform = LassoTransform(pivotX = bounds.centerX, pivotY = bounds.centerY)
            return LassoDownResult.StartedTransform(state, null)
        }

        // Priority 4: Outside selectionBounds -> deselect & exit to IDLE
        clearSelection()
        return LassoDownResult.Deselected
    }

    /**
     * Updates [liveTransform] at 120Hz during MOVING / SCALING / ROTATING.
     */
    fun onActionMove(
        worldX: Float,
        worldY: Float,
        clampPageBounds: BoundingBox? = null,
    ): LassoTransform {
        val bounds = selectionBounds ?: return LassoTransform.IDENTITY
        liveTransform = when (state) {
            LassoState.MOVING -> {
                var dx = worldX - dragStartWorldX
                var dy = worldY - dragStartWorldY
                if (clampPageBounds != null) {
                    val minDx = clampPageBounds.minX - bounds.minX
                    val maxDx = clampPageBounds.maxX - bounds.maxX
                    val minDy = clampPageBounds.minY - bounds.minY
                    val maxDy = clampPageBounds.maxY - bounds.maxY
                    if (minDx <= maxDx) dx = dx.coerceIn(minDx, maxDx)
                    if (minDy <= maxDy) dy = dy.coerceIn(minDy, maxDy)
                }
                LassoTransform(
                    translateX = dx,
                    translateY = dy,
                    pivotX = bounds.centerX,
                    pivotY = bounds.centerY,
                )
            }

            LassoState.SCALING -> {
                val handle = activeHandle ?: return liveTransform
                val origW = bounds.width.coerceAtLeast(12f)
                val origH = bounds.height.coerceAtLeast(12f)
                val (sx, sy) = when (handle) {
                    LassoHandle.CORNER_TL, LassoHandle.CORNER_TR, LassoHandle.CORNER_BR, LassoHandle.CORNER_BL -> {
                        val d0 = hypot(dragStartWorldX - anchorWorldX, dragStartWorldY - anchorWorldY).coerceAtLeast(12f)
                        val d1 = hypot(worldX - anchorWorldX, worldY - anchorWorldY).coerceAtLeast(6f)
                        val uniform = (d1 / d0).coerceIn(0.15f, 6.0f)
                        uniform to uniform
                    }
                    LassoHandle.EDGE_RIGHT -> {
                        val nextW = (worldX - anchorWorldX).coerceAtLeast(12f)
                        (nextW / origW).coerceIn(0.15f, 6.0f) to 1f
                    }
                    LassoHandle.EDGE_LEFT -> {
                        val nextW = (anchorWorldX - worldX).coerceAtLeast(12f)
                        (nextW / origW).coerceIn(0.15f, 6.0f) to 1f
                    }
                    LassoHandle.EDGE_BOTTOM -> {
                        val nextH = (worldY - anchorWorldY).coerceAtLeast(12f)
                        1f to (nextH / origH).coerceIn(0.15f, 6.0f)
                    }
                    LassoHandle.EDGE_TOP -> {
                        val nextH = (anchorWorldY - worldY).coerceAtLeast(12f)
                        1f to (nextH / origH).coerceIn(0.15f, 6.0f)
                    }
                    LassoHandle.ROTATE -> 1f to 1f
                }
                LassoTransform(
                    scaleX = sx,
                    scaleY = sy,
                    pivotX = anchorWorldX,
                    pivotY = anchorWorldY,
                )
            }

            LassoState.ROTATING -> {
                val currAngleDeg = Math.toDegrees(
                    atan2((worldY - anchorWorldY).toDouble(), (worldX - anchorWorldX).toDouble()),
                ).toFloat()
                var deltaDeg = currAngleDeg - rotateStartAngleDeg
                while (deltaDeg > 180f) deltaDeg -= 360f
                while (deltaDeg < -180f) deltaDeg += 360f

                // Optional snap to 0° / 45° / 90° / 135° / 180° within ±4°
                val nearest45 = (deltaDeg / 45f).roundToInt() * 45f
                if (abs(deltaDeg - nearest45) <= rotateSnapToleranceDeg) {
                    deltaDeg = nearest45
                }
                LassoTransform(
                    rotationDeg = deltaDeg,
                    pivotX = anchorWorldX,
                    pivotY = anchorWorldY,
                )
            }

            else -> LassoTransform.IDENTITY
        }
        return liveTransform
    }

    /**
     * Finalizes the active drag transform on ACTION_UP, returning the baked [LassoTransform]
     * and transitioning back to `SELECTED` with updated `selectionBounds`.
     */
    fun onActionUp(): LassoTransform {
        val committed = liveTransform
        val oldBounds = selectionBounds
        if (isTransforming && oldBounds != null) {
            selectionBounds = if (committed.isIdentity) oldBounds else committed.transformBounds(oldBounds)
            state = LassoState.SELECTED
        } else if (state == LassoState.DRAWING_LOOP) {
            state = if (hasSelection) LassoState.SELECTED else LassoState.IDLE
        }
        activeHandle = null
        liveTransform = LassoTransform.IDENTITY
        return committed
    }

    private fun oppositeAnchorFor(handle: LassoHandle, bounds: BoundingBox): Pair<Float, Float> = when (handle) {
        LassoHandle.CORNER_TL -> bounds.maxX to bounds.maxY
        LassoHandle.CORNER_TR -> bounds.minX to bounds.maxY
        LassoHandle.CORNER_BR -> bounds.minX to bounds.minY
        LassoHandle.CORNER_BL -> bounds.maxX to bounds.minY
        LassoHandle.EDGE_TOP -> bounds.centerX to bounds.maxY
        LassoHandle.EDGE_RIGHT -> bounds.minX to bounds.centerY
        LassoHandle.EDGE_BOTTOM -> bounds.centerX to bounds.minY
        LassoHandle.EDGE_LEFT -> bounds.maxX to bounds.centerY
        LassoHandle.ROTATE -> bounds.centerX to bounds.centerY
    }

    companion object {
        const val POLYGON_INCLUSION_RATIO: Float = 0.40f

        /**
         * Ray-casting Point-in-Polygon test.
         */
        fun isPointInPolygon(x: Float, y: Float, polygon: List<StrokePoint>): Boolean {
            val n = polygon.size
            if (n < 3) return false
            var inside = false
            var j = n - 1
            for (i in 0 until n) {
                val xi = polygon[i].x
                val yi = polygon[i].y
                val xj = polygon[j].x
                val yj = polygon[j].y
                val intersects = ((yi > y) != (yj > y)) &&
                    (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { abs(it) > 1e-6f } ?: 1e-6f) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }

        /**
         * Returns true if `> 40%` of [stroke]'s points lie inside [lassoPolygon].
         */
        fun isStrokeInsideLassoPolygon(stroke: VectorStroke, lassoPolygon: List<StrokePoint>): Boolean {
            if (stroke.points.isEmpty() || lassoPolygon.size < 3) return false
            val polyBox = BoundingBox.fromPoints(lassoPolygon)
            if (!stroke.bbox.intersects(polyBox)) return false
            var insideCount = 0
            for (pt in stroke.points) {
                if (isPointInPolygon(pt.x, pt.y, lassoPolygon)) {
                    insideCount++
                }
            }
            return (insideCount.toFloat() / stroke.points.size.toFloat()) > POLYGON_INCLUSION_RATIO
        }

        /**
         * Returns true if a rectangular object (TextBox, MathResultObject, AI Card, Image)
         * has its center or `> 40%` of its 5-point sample grid inside [lassoPolygon].
         */
        fun isBoxInsideLassoPolygon(box: BoundingBox, lassoPolygon: List<StrokePoint>): Boolean {
            if (lassoPolygon.size < 3) return false
            val polyBox = BoundingBox.fromPoints(lassoPolygon)
            if (!box.intersects(polyBox)) return false
            if (isPointInPolygon(box.centerX, box.centerY, lassoPolygon)) return true
            var hits = 0
            if (isPointInPolygon(box.minX, box.minY, lassoPolygon)) hits++
            if (isPointInPolygon(box.maxX, box.minY, lassoPolygon)) hits++
            if (isPointInPolygon(box.maxX, box.maxY, lassoPolygon)) hits++
            if (isPointInPolygon(box.minX, box.maxY, lassoPolygon)) hits++
            return (hits / 5.0f) > POLYGON_INCLUSION_RATIO
        }

        /**
         * Permanently bakes [transform] into [stroke]'s coordinates and `baseWidth`,
         * optionally clamping inside [clampPageBounds] when in NOTEBOOK mode.
         */
        fun bakeStroke(
            stroke: VectorStroke,
            transform: LassoTransform,
            clampPageBounds: BoundingBox? = null,
        ): VectorStroke {
            if (transform.isIdentity) return stroke
            val rotRad = (transform.rotationDeg * PI / 180.0).toFloat()
            val bakedPoints = stroke.points.map { pt ->
                val (tx, ty) = transform.transformPoint(pt.x, pt.y)
                val (fx, fy) = if (clampPageBounds != null) {
                    NotebookPageLayout.clampPointToBounds(tx, ty, clampPageBounds)
                } else {
                    tx to ty
                }
                pt.copy(x = fx, y = fy, rot = pt.rot + rotRad)
            }
            val newWidth = (stroke.baseWidth * transform.uniformWidthScale).coerceIn(0.5f, 300f)
            val newBbox = if (stroke.isEraserMask) {
                BoundingBox.fromPoints(bakedPoints).expandBy(newWidth * 0.5f)
            } else {
                BoundingBox.fromPoints(bakedPoints)
            }
            return stroke.copy(
                baseWidth = newWidth,
                points = bakedPoints,
                bbox = newBbox,
            )
        }

        /**
         * Finds all non-destructive `EraserMask` strokes on the same layer that were drawn AFTER
         * any stroke in [selectedStrokes] (`mask.orderIndex > s.orderIndex`) and whose bounding box
         * intersects that stroke. Used so Lasso Move / Scale / Rotate preserves curved eraser cutouts!
         */
        fun findAttachedLocalMasks(
            selectedStrokes: List<VectorStroke>,
            allDocumentStrokes: Collection<VectorStroke>,
        ): List<VectorStroke> {
            if (selectedStrokes.isEmpty()) return emptyList()
            val out = LinkedHashMap<String, VectorStroke>()
            for (candidate in allDocumentStrokes) {
                if (!candidate.isEraserMask) continue
                val maskBox = candidate.bbox.expandBy((candidate.baseWidth * 0.5f).coerceAtLeast(4f))
                for (sel in selectedStrokes) {
                    if (sel.isEraserMask) continue
                    if (candidate.layerId != sel.layerId) continue
                    if (candidate.orderIndex <= sel.orderIndex) continue
                    val selBox = sel.bbox.expandBy((sel.baseWidth * 0.5f).coerceAtLeast(4f))
                    if (maskBox.intersects(selBox)) {
                        out[candidate.strokeId] = candidate
                        break
                    }
                }
            }
            return out.values.sortedWith(compareBy<VectorStroke> { it.orderIndex }.thenBy { it.createdAt })
        }
    }
}
