package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokeBrushParams
import kotlinx.serialization.Serializable

@Serializable
enum class ArtBrushCategory(val titleRo: String) {
    OIL("Ulei"),
    WATERCOLOR("Acuarelă"),
    ACRYLIC("Acrilic"),
    CHARCOAL("Cărbune"),
    GRAPHITE("Grafit"),
    PASTEL("Pastel"),
    INK_SUMI("Ink / Sumi"),
    BLENDER("Blender"),
    TEXTURE("Texturi"),
    IMPORTED("Importate"),
}

@Serializable
enum class ArtBrushTipKind {
    ROUND_SOFT,
    BRISTLE_FAN,
    FLAT_CHISEL,
    WATERCOLOR_ORGANIC,
    CHARCOAL_CHALK,
    GRAPHITE_TOOTH,
    SPATTER_STIPPLE,
    CUSTOM_RASTER,
}

@Serializable
data class ArtBrushPreset(
    val id: String,
    val name: String,
    val packName: String,
    val author: String = "MyPaint / Krita CC0",
    val license: String = "CC0-1.0",
    val category: ArtBrushCategory,
    val mappedTool: BrushTool,
    val tipKind: ArtBrushTipKind = ArtBrushTipKind.ROUND_SOFT,
    val grainKind: String = "none", // "none", "cold_press", "canvas", "charcoal", "graphite"
    val dualTextureStrength: Float = 0.35f,
    val barrelRollRotation: Boolean = true,
    val baseWidth: Float = 14f,
    val params: StrokeBrushParams = StrokeBrushParams(),
    val isImported: Boolean = false,
    val customTipFile: String? = null,
) {
    fun toToolConfig(colorHex: String): ToolConfig {
        val def = ProBrushEngine.definitionFor(mappedTool)
        return ToolConfig(
            tool = mappedTool,
            colorHex = colorHex,
            thickness = baseWidth.coerceIn(def.minThickness, def.maxThickness),
            params = params.copy(brushId = id),
        )
    }
}

@Serializable
data class ArtBrushPackFile(
    val packId: String,
    val packName: String,
    val author: String,
    val license: String = "CC0-1.0",
    val brushes: List<ArtBrushPreset>,
)

/**
 * Decoded grayscale/alpha brush tip extracted from `.gbr`, `.abr`, or `.png`.
 * Stored as an 8-bit alpha mask (0..255) so rendering with white RGB never darkens pigments on dark canvas.
 */
class DecodedRasterBrushTip(
    val name: String,
    val width: Int,
    val height: Int,
    val alphaPixels: ByteArray,
    val spacing: Float = 0.20f,
    val rawPngBytes: ByteArray? = null,
)
