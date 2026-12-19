package com.smartnotes.engine.spatial

import com.smartnotes.engine.model.BoundingBox
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow

data class TileRange(
    val minTx: Int,
    val maxTx: Int,
    val minTy: Int,
    val maxTy: Int,
) {
    val tileCount: Int get() = ((maxTx - minTx + 1).coerceAtLeast(0)) * ((maxTy - minTy + 1).coerceAtLeast(0))
}

data class TileCoordKey(
    val layerId: String,
    val lodBucket: Int,
    val tileX: Int,
    val tileY: Int,
)

/**
 * Pure-Kotlin 512x512 World Tile Grid & Power-of-2 LOD Math for [TiledCanvasCache].
 *
 * Keeps tile rasterization O(1) at steady state:
 * - Quantizes camera zoom into power-of-2 [lodBucket] steps (`2^bucket` px per world unit)
 *   so smooth pinch-zoom does not thrash cached tiles on every frame.
 * - Maps any world [BoundingBox] to the exact 1..N intersecting `(tileX, tileY)` coordinates
 *   for O(1) incremental stroke commits and selective region invalidation.
 */
object TileGridMath {
    const val TILE_SIZE_PX: Int = 512
    const val MIN_LOD_BUCKET: Int = -3 // 0.125x px/world (extreme zoom-out)
    const val MAX_LOD_BUCKET: Int = 2  // 4.0x px/world (deep zoom-in)

    private val LN2 = ln(2.0)

    /**
     * Quantizes zoom into discrete 2x LOD buckets so tiles stay sharp across zoom levels
     * without re-rendering on small zoom adjustments.
     */
    fun lodBucketForZoom(zoom: Float): Int {
        val safeZoom = if (zoom.isFinite() && zoom > 0.01f) zoom else 1.0f
        // Step up LOD slightly early (ceil(log2(zoom))) so text/ink never looks blurry
        val raw = floor(ln(safeZoom.toDouble()) / LN2 + 0.35).toInt()
        return raw.coerceIn(MIN_LOD_BUCKET, MAX_LOD_BUCKET)
    }

    /** Pixels per world unit for a given [lodBucket]. */
    fun pixelsPerWorldUnit(lodBucket: Int): Float =
        2.0.pow(lodBucket.coerceIn(MIN_LOD_BUCKET, MAX_LOD_BUCKET).toDouble()).toFloat()

    /** World-space width & height covered by one 512x512 tile at [lodBucket]. */
    fun worldTileSize(lodBucket: Int): Float =
        TILE_SIZE_PX.toFloat() / pixelsPerWorldUnit(lodBucket)

    fun tileRangeForBounds(bounds: BoundingBox, lodBucket: Int): TileRange {
        val tileWorld = worldTileSize(lodBucket)
        val minTx = floor(bounds.minX / tileWorld).toInt()
        val maxTx = floor(bounds.maxX / tileWorld).toInt()
        val minTy = floor(bounds.minY / tileWorld).toInt()
        val maxTy = floor(bounds.maxY / tileWorld).toInt()
        return TileRange(minTx, maxTx, minTy, maxTy)
    }

    fun tileWorldBounds(tileX: Int, tileY: Int, lodBucket: Int): BoundingBox {
        val tileWorld = worldTileSize(lodBucket)
        val minX = tileX * tileWorld
        val minY = tileY * tileWorld
        return BoundingBox(minX, minY, minX + tileWorld, minY + tileWorld)
    }
}
