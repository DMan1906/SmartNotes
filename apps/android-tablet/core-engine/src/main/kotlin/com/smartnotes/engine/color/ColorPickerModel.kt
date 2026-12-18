package com.smartnotes.engine.color

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class HsbColor(
    val hue: Float,        // 0..360
    val saturation: Float, // 0..1
    val brightness: Float, // 0..1
    val alpha: Float = 1f, // 0..1
)

data class CustomColorPalette(
    val id: String,
    val name: String,
    val hexColors: List<String>,
)

enum class ColorHarmonyMode(val labelRo: String) {
    COMPLEMENTARY("Complementare"),
    ANALOGOUS("Analoge"),
    TRIADIC("Triadice"),
    SPLIT_COMPLEMENTARY("Split-Compl."),
}

/**
 * Color Picker model supporting Color Wheel / HSB sliders, HEX parsing/formatting,
 * recent colors history, custom saved palettes, and Eyedropper selection.
 */
object ColorMath {

    fun hsbToHexRgba(hsb: HsbColor): String {
        val h = ((hsb.hue % 360f) + 360f) % 360f
        val s = hsb.saturation.coerceIn(0f, 1f)
        val v = hsb.brightness.coerceIn(0f, 1f)
        val a = (hsb.alpha.coerceIn(0f, 1f) * 255f).roundToInt()

        val c = v * s
        val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }

        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return "#%02X%02X%02X%02X".format(r, g, b, a)
    }

    fun hexToHsb(hex: String): HsbColor {
        val clean = hex.trim().removePrefix("#")
        require(clean.length == 6 || clean.length == 8) { "Invalid hex color: $hex" }
        val r = clean.substring(0, 2).toInt(16) / 255f
        val g = clean.substring(2, 4).toInt(16) / 255f
        val b = clean.substring(4, 6).toInt(16) / 255f
        val a = if (clean.length == 8) clean.substring(6, 8).toInt(16) / 255f else 1f

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC

        val hue = when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (maxC == 0f) 0f else delta / maxC
        return HsbColor(hue = hue, saturation = sat, brightness = maxC, alpha = a)
    }

    fun hexToArgbInt(hex: String): Int {
        val clean = hex.trim().removePrefix("#")
        val r = clean.substring(0, 2).toInt(16)
        val g = clean.substring(2, 4).toInt(16)
        val b = clean.substring(4, 6).toInt(16)
        val a = if (clean.length == 8) clean.substring(6, 8).toInt(16) else 255
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun computeHarmony(hex: String, mode: ColorHarmonyMode): List<String> {
        val base = runCatching { hexToHsb(hex) }.getOrDefault(HsbColor(260f, 0.7f, 0.95f))
        val offsets = when (mode) {
            ColorHarmonyMode.COMPLEMENTARY -> listOf(0f, 180f)
            ColorHarmonyMode.ANALOGOUS -> listOf(-30f, 0f, 30f)
            ColorHarmonyMode.TRIADIC -> listOf(0f, 120f, 240f)
            ColorHarmonyMode.SPLIT_COMPLEMENTARY -> listOf(0f, 150f, 210f)
        }
        return offsets.map { d ->
            hsbToHexRgba(base.copy(hue = (base.hue + d + 360f) % 360f))
        }
    }

    val DEFAULT_PALETTES = listOf(
        CustomColorPalette(
            id = "pal_electric",
            name = "Smart Notes Electric",
            hexColors = listOf("#F8FAFCFF", "#8B5CF6FF", "#38BDF8FF", "#34D399FF", "#FBBF24FF", "#F43F5EFF"),
        ),
        CustomColorPalette(
            id = "pal_highlighters",
            name = "Highlighters",
            hexColors = listOf("#FDE04766", "#A78BFA66", "#67E8F966", "#86EFAC66", "#FDA4AF66"),
        ),
    )
}
