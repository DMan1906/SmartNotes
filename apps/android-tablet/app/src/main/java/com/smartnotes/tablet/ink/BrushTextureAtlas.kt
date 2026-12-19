package com.smartnotes.tablet.ink

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pre-generated procedural brush texture & stamp atlas created ONCE at startup.
 * Guarantees ZERO Bitmap / Shader / BlurMaskFilter allocations inside onDraw() at 120Hz.
 */
object BrushTextureAtlas {

    val graphiteGrainBitmap: Bitmap by lazy { generatePaperGrainBitmap(128, seed = 101, fine = true) }
    val charcoalGrainBitmap: Bitmap by lazy { generatePaperGrainBitmap(128, seed = 202, fine = false) }
    val halftoneBitmap: Bitmap by lazy { generateHalftoneBitmap(32) }

    val graphiteShader: BitmapShader by lazy {
        BitmapShader(graphiteGrainBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    val charcoalShader: BitmapShader by lazy {
        BitmapShader(charcoalGrainBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    val halftoneShader: BitmapShader by lazy {
        BitmapShader(halftoneBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    val softGaussianStamp: Bitmap by lazy { generateGaussianSoftStamp(128, sigma = 0.34f) }
    val hardAirbrushStamp: Bitmap by lazy { generateGaussianSoftStamp(128, sigma = 0.56f) }
    val wetPigmentStamp: Bitmap by lazy { generateWetPigmentStamp(128) }
    val bristleStamp: Bitmap by lazy { generateBristleStamp(128) }
    val stippleStamp: Bitmap by lazy { generateStippleStamp(128) }
    val coldPressPaperBitmap: Bitmap by lazy { generatePaperGrainBitmap(128, seed = 404, fine = true) }
    val canvasWeaveBitmap: Bitmap by lazy { generateCanvasWeaveBitmap(128) }

    /**
     * Thread-safe registry of pre-cached dual-brush & imported raster brush tips (`.gbr`, `.abr`, `.png`).
     * Keyed by `brushId`. Populated once on load/import -> ZERO allocations inside `onDraw()`.
     */
    private val customTips = ConcurrentHashMap<String, Bitmap>()

    fun registerCustomTip(brushId: String, tipBitmap: Bitmap) {
        if (brushId.isNotBlank()) {
            customTips[brushId] = tipBitmap
        }
    }

    fun getCustomTip(brushId: String): Bitmap? =
        if (brushId.isBlank()) null else customTips[brushId]

    fun clearCustomTips() {
        customTips.clear()
    }

    /**
     * Multiplies a brush tip alpha mask with a paper/canvas grain texture ONCE at load/import time
     * to produce a genuine dual-brush stamp ready for 120Hz zero-allocation rendering.
     */
    fun buildDualTextureStamp(
        baseTip: Bitmap,
        grainKind: String,
        dualStrength: Float,
    ): Bitmap {
        val grainBmp = when (grainKind.lowercase()) {
            "cold_press" -> coldPressPaperBitmap
            "canvas" -> canvasWeaveBitmap
            "charcoal" -> charcoalGrainBitmap
            "graphite" -> graphiteGrainBitmap
            else -> return baseTip
        }
        val strength = dualStrength.coerceIn(0f, 0.95f)
        if (strength <= 0.02f) return baseTip

        val w = baseTip.width.coerceIn(16, 256)
        val h = baseTip.height.coerceIn(16, 256)
        val scaledTip = if (baseTip.width == w && baseTip.height == h) {
            baseTip
        } else {
            Bitmap.createScaledBitmap(baseTip, w, h, true)
        }
        val tipPixels = IntArray(w * h)
        scaledTip.getPixels(tipPixels, 0, w, 0, 0, w, h)

        val gw = grainBmp.width
        val gh = grainBmp.height
        val grainPixels = IntArray(gw * gh)
        grainBmp.getPixels(grainPixels, 0, gw, 0, 0, gw, gh)

        val outPixels = IntArray(w * h)
        for (y in 0 until h) {
            val gy = y % gh
            val gRow = gy * gw
            val tRow = y * w
            for (x in 0 until w) {
                val tipA = (tipPixels[tRow + x] ushr 24) and 0xFF
                if (tipA == 0) {
                    outPixels[tRow + x] = 0
                } else {
                    val grainA = ((grainPixels[gRow + (x % gw)] ushr 24) and 0xFF) / 255f
                    val mod = (1f - strength) + strength * grainA
                    val finalA = (tipA * mod).toInt().coerceIn(0, 255)
                    outPixels[tRow + x] = (finalA shl 24) or 0x00FFFFFF
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Converts a 1-bpp alpha pixel array (from `.gbr` or `.abr`) into a white-RGB ARGB_8888 stamp bitmap.
     */
    fun alphaMaskToWhiteStamp(width: Int, height: Int, alphaPixels: ByteArray): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        val limit = minOf(pixels.size, alphaPixels.size)
        for (i in 0 until limit) {
            val a = alphaPixels[i].toInt() and 0xFF
            pixels[i] = (a shl 24) or 0x00FFFFFF
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun generatePaperGrainBitmap(size: Int, seed: Int, fine: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = Random(seed)
        val pixels = IntArray(size * size)
        // Generate tiled multi-octave paper tooth with authentic micro-voids
        val coarseGrid = FloatArray(16 * 16) { rng.nextFloat() }
        for (y in 0 until size) {
            val gy = (y * 16f / size)
            val y0 = gy.toInt() and 15
            val y1 = (y0 + 1) and 15
            val fy = gy - gy.toInt()
            for (x in 0 until size) {
                val gx = (x * 16f / size)
                val x0 = gx.toInt() and 15
                val x1 = (x0 + 1) and 15
                val fx = gx - gx.toInt()
                val v00 = coarseGrid[y0 * 16 + x0]
                val v10 = coarseGrid[y0 * 16 + x1]
                val v01 = coarseGrid[y1 * 16 + x0]
                val v11 = coarseGrid[y1 * 16 + x1]
                val top = v00 + (v10 - v00) * fx
                val bot = v01 + (v11 - v01) * fx
                val paperWave = top + (bot - top) * fy
                val microNoise = rng.nextFloat()
                val combined = if (fine) {
                    paperWave * 0.45f + microNoise * 0.55f
                } else {
                    paperWave * 0.65f + microNoise * 0.35f
                }
                // Carve realistic paper valleys (micro-voids) so pencil/charcoal NEVER looks like solid plastic ink
                val threshold = if (fine) 0.34f else 0.46f
                val alphaNorm = if (combined < threshold) {
                    ((combined / threshold) * 0.14f)
                } else {
                    ((combined - threshold) / (1f - threshold)).let { it * 0.85f + 0.15f }
                }.coerceIn(0f, 1f)
                val a = (alphaNorm * 255f).toInt().coerceIn(0, 255)
                pixels[y * size + x] = (a shl 24) or 0x00FFFFFF
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp
    }

    private fun generateHalftoneBitmap(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val step = size / 4f
        val r = step * 0.33f
        for (row in 0 until 4) {
            val offsetX = if (row % 2 == 0) 0f else step * 0.5f
            for (col in 0 until 4) {
                val cx = (col * step + offsetX + step * 0.5f) % size
                val cy = row * step + step * 0.5f
                c.drawCircle(cx, cy, r, p)
            }
        }
        return bmp
    }

    private fun generateGaussianSoftStamp(size: Int, sigma: Float): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val half = size * 0.5f
        val inv2Sigma2 = 1f / (2f * sigma * sigma)
        for (y in 0 until size) {
            val dy = (y + 0.5f - half) / half
            for (x in 0 until size) {
                val dx = (x + 0.5f - half) / half
                val r2 = dx * dx + dy * dy
                val alpha = if (r2 >= 1f) {
                    0
                } else {
                    val g = exp(-r2 * inv2Sigma2)
                    val edgeFade = (1f - r2).coerceIn(0f, 1f)
                    ((g * edgeFade) * 255f).toInt().coerceIn(0, 255)
                }
                pixels[y * size + x] = (alpha shl 24) or 0x00FFFFFF
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp
    }

    /**
     * Generates an organic marbled alpha-only wet watercolor stamp:
     * - Pure white RGB (0x00FFFFFF) so tinting NEVER muddies colors toward black on dark canvases.
     * - Alpha-only internal paper granulation (0.55..0.90) + concentrated edge pigment pooling (up to 1.0 alpha).
     */
    private fun generateWetPigmentStamp(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val rng = Random(777)
        val half = size * 0.5f
        val marble = FloatArray(size * size) { rng.nextFloat() }
        for (y in 0 until size) {
            val dy = (y + 0.5f - half) / half
            for (x in 0 until size) {
                val dx = (x + 0.5f - half) / half
                val ang = atan2(dy.toDouble(), dx.toDouble()).toFloat()
                // Organic irregular wet boundary
                val boundary = 0.88f + 0.07f * sin(ang * 3f) + 0.04f * cos(ang * 5f + 1.1f)
                val r = hypot(dx, dy) / boundary
                val alpha = if (r >= 1f) {
                    0
                } else {
                    // Alpha-only granulation mask (0.55..0.88 inside) + higher-opacity edge pool around r = 0.78..0.92
                    val wave = 0.5f + 0.5f * sin((dx * 4.8f + dy * 4.1f) * PI.toFloat())
                    val grain = marble[y * size + x] * 0.28f + wave * 0.72f
                    val centerAlpha = 0.55f + 0.30f * grain
                    val edgePool = exp(-((r - 0.83f) * (r - 0.83f)) / 0.016f) * 0.38f
                    val outerTaper = ((1f - r) / 0.12f).coerceIn(0f, 1f)
                    ((centerAlpha + edgePool).coerceIn(0f, 1f) * outerTaper * 255f).toInt().coerceIn(0, 255)
                }
                pixels[y * size + x] = (alpha shl 24) or 0x00FFFFFF
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp
    }

    /**
     * Multi-bristle directional oil/gouache/sumi stamp with distinct bristle striations.
     */
    private fun generateBristleStamp(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rng = Random(303)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val count = 15
        for (i in 0 until count) {
            val frac = (i + 0.5f) / count
            val y = size * (0.14f + frac * 0.72f)
            val rx = size * (0.28f + rng.nextFloat() * 0.18f)
            val ry = size * (0.025f + rng.nextFloat() * 0.035f)
            val cx = size * (0.45f + (rng.nextFloat() - 0.5f) * 0.16f)
            p.color = (((140 + rng.nextInt(115)) shl 24) or 0x00FFFFFF)
            c.drawOval(cx - rx, y - ry, cx + rx, y + ry, p)
        }
        return bmp
    }

    private fun generateStippleStamp(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rng = Random(909)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val half = size * 0.5f
        for (i in 0 until 46) {
            val ang = rng.nextFloat() * 2f * PI.toFloat()
            val dist = kotlin.math.sqrt(rng.nextFloat()) * (half * 0.88f)
            val cx = half + cos(ang) * dist
            val cy = half + sin(ang) * dist
            val r = 1.4f + rng.nextFloat() * 3.8f
            val a = 110 + rng.nextInt(145)
            p.color = (a shl 24) or 0x00FFFFFF
            c.drawCircle(cx, cy, r, p)
        }
        return bmp
    }

    private fun generateCanvasWeaveBitmap(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val rng = Random(505)
        for (y in 0 until size) {
            val warp = 0.5f + 0.5f * sin(y * PI.toFloat() * 2f / 8f)
            for (x in 0 until size) {
                val weft = 0.5f + 0.5f * cos(x * PI.toFloat() * 2f / 8f)
                val weave = (warp * 0.52f + weft * 0.48f) * 0.78f + rng.nextFloat() * 0.22f
                val a = (weave.coerceIn(0.18f, 1f) * 255f).toInt()
                pixels[y * size + x] = (a shl 24) or 0x00FFFFFF
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp
    }
}
