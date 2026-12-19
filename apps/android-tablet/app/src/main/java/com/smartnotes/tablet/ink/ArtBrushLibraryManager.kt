package com.smartnotes.tablet.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.smartnotes.engine.brush.ArtBrushCategory
import com.smartnotes.engine.brush.ArtBrushPackFile
import com.smartnotes.engine.brush.ArtBrushPackParser
import com.smartnotes.engine.brush.ArtBrushPreset
import com.smartnotes.engine.brush.ArtBrushTipKind
import com.smartnotes.engine.brush.DecodedRasterBrushTip
import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokeBrushParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * Manages the bundled Open-Source CC0 Art Brush Packs (MyPaint Classic/Dieterle/Ramon/Kaerhon + Krita/David Revoy)
 * and user-imported brushes (`.myb`, `.gbr`, `.abr`, `.zip`, `.png`), pre-caching all dual-texture & raster tips
 * in [BrushTextureAtlas] for zero-allocation 120Hz rendering via [TiledCanvasCache].
 */
class ArtBrushLibraryManager(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val importedDir: File
        get() = File(context.filesDir, "imported_brushes").apply { mkdirs() }

    private val importedManifestFile: File
        get() = File(importedDir, "imported_manifest.json")

    private val bundledAssetPacks = listOf(
        "brush_packs/mypaint_classic_cc0.json",
        "brush_packs/mypaint_dieterle_cc0.json",
        "brush_packs/mypaint_ramon_cc0.json",
        "brush_packs/mypaint_kaerhon_cc0.json",
        "brush_packs/krita_revoy_organic_cc0.json",
    )

    suspend fun loadAllPresets(): List<ArtBrushPreset> = withContext(Dispatchers.IO) {
        val result = ArrayList<ArtBrushPreset>(64)

        // 1. Load bundled CC0 open-source brush packs from assets
        for (assetPath in bundledAssetPacks) {
            runCatching {
                val text = context.assets.open(assetPath).bufferedReader().use { it.readText() }
                val pack = json.decodeFromString<ArtBrushPackFile>(text)
                pack.brushes.forEach { preset ->
                    registerDualTipForPreset(preset, customBitmap = null)
                    result += preset
                }
            }
        }

        // 2. Load user-imported brushes from filesDir/imported_brushes/
        val imported = loadImportedPresetsSync()
        for (preset in imported) {
            val tipBmp = preset.customTipFile?.let { fileName ->
                val f = File(importedDir, fileName)
                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
            }
            registerDualTipForPreset(preset, customBitmap = tipBmp)
            result += preset
        }

        result
    }

    suspend fun importBrushFromUri(uri: Uri): Result<List<ArtBrushPreset>> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveFileName(uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Nu s-a putut citi fișierul selectat.")
            require(bytes.isNotEmpty()) { "Fișierul selectat este gol." }

            val lower = fileName.lowercase()
            val parsed: List<Pair<ArtBrushPreset, DecodedRasterBrushTip?>> = when {
                lower.endsWith(".myb") -> {
                    listOf(ArtBrushPackParser.parseMyPaintMyb(fileName, bytes.toString(Charsets.UTF_8)) to null)
                }
                lower.endsWith(".gbr") -> {
                    listOf(ArtBrushPackParser.parseGimpGbr(fileName, bytes))
                }
                lower.endsWith(".abr") -> {
                    ArtBrushPackParser.parsePhotoshopAbr(fileName, bytes)
                }
                lower.endsWith(".zip") -> {
                    ArtBrushPackParser.parseZipBrushPack(fileName, bytes)
                }
                lower.endsWith(".png") -> {
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: throw IllegalArgumentException("Imagine PNG invalidă pentru brush tip.")
                    val clean = fileName.substringBeforeLast('.').ifBlank { "Custom Tip" }
                    val id = "imp_png_${clean.lowercase().replace(Regex("[^a-z0-9]+"), "_")}_${Math.abs(bytes.size)}"
                    val preset = ArtBrushPreset(
                        id = id,
                        name = clean.replace('_', ' '),
                        packName = "Importate (.png)",
                        author = "Custom PNG Tip",
                        license = "Imported",
                        category = ArtBrushCategory.IMPORTED,
                        mappedTool = BrushTool.OIL_IMPASTO,
                        tipKind = ArtBrushTipKind.CUSTOM_RASTER,
                        grainKind = "cold_press",
                        dualTextureStrength = 0.25f,
                        baseWidth = 28f,
                        params = StrokeBrushParams(
                            brushId = id,
                            opacity = 0.90f,
                            pressureSensitivity = 0.78f,
                            tiltSensitivity = 0.55f,
                            spacing = 0.18f,
                        ),
                        isImported = true,
                        customTipFile = "$id.png",
                    )
                    val tip = DecodedRasterBrushTip(clean, bmp.width, bmp.height, ByteArray(0), 0.18f, bytes)
                    listOf(preset to tip)
                }
                lower.endsWith(".json") -> {
                    val text = bytes.toString(Charsets.UTF_8)
                    runCatching {
                        json.decodeFromString<ArtBrushPackFile>(text).brushes.map {
                            it.copy(category = ArtBrushCategory.IMPORTED, isImported = true) to null
                        }
                    }.getOrElse {
                        listOf(ArtBrushPackParser.parseMyPaintMyb(fileName, text) to null)
                    }
                }
                else -> throw IllegalArgumentException(
                    "Format nesuportat ($fileName). Formate suportate: .myb, .gbr, .abr, .zip, .png, .json",
                )
            }

            val existing = loadImportedPresetsSync().toMutableList()
            val newlyAdded = ArrayList<ArtBrushPreset>(parsed.size)

            for ((preset, tip) in parsed) {
                var savedBitmap: Bitmap? = null
                if (tip != null && preset.customTipFile != null) {
                    val outFile = File(importedDir, preset.customTipFile!!)
                    savedBitmap = decodeAndNormalizeTipToWhiteAlpha(tip)
                    if (savedBitmap != null) {
                        FileOutputStream(outFile).use { fos ->
                            savedBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                        }
                    }
                }
                registerDualTipForPreset(preset, savedBitmap)
                existing.removeAll { it.id == preset.id }
                existing.add(0, preset)
                newlyAdded += preset
            }

            importedManifestFile.writeText(json.encodeToString(existing))
            newlyAdded
        }
    }

    private fun decodeAndNormalizeTipToWhiteAlpha(tip: DecodedRasterBrushTip): Bitmap? {
        val rawBmp = when {
            tip.rawPngBytes != null -> BitmapFactory.decodeByteArray(tip.rawPngBytes, 0, tip.rawPngBytes!!.size)
            tip.width > 0 && tip.height > 0 && tip.alphaPixels.isNotEmpty() -> {
                return BrushTextureAtlas.alphaMaskToWhiteStamp(tip.width, tip.height, tip.alphaPixels)
            }
            else -> null
        } ?: return null

        // Convert any imported PNG (grayscale or RGBA) into pure-white RGB + alpha mask
        val w = rawBmp.width.coerceIn(16, 256)
        val h = rawBmp.height.coerceIn(16, 256)
        val scaled = if (rawBmp.width == w && rawBmp.height == h) rawBmp else Bitmap.createScaledBitmap(rawBmp, w, h, true)
        val src = IntArray(w * h)
        scaled.getPixels(src, 0, w, 0, 0, w, h)
        var hasTransparent = false
        for (px in src) {
            if (((px ushr 24) and 0xFF) < 245) {
                hasTransparent = true
                break
            }
        }
        val dst = IntArray(w * h)
        for (i in src.indices) {
            val px = src[i]
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val lum = (0.299f * r + 0.587f * g + 0.114f * b).toInt().coerceIn(0, 255)
            // If opaque grayscale PNG (white background, black ink tip), invert luminance into alpha
            val maskA = if (hasTransparent) a else (255 - lum)
            dst[i] = (maskA shl 24) or 0x00FFFFFF
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(dst, 0, w, 0, 0, w, h)
        }
    }

    private fun registerDualTipForPreset(preset: ArtBrushPreset, customBitmap: Bitmap?) {
        // Only register a custom dual-texture tip when the preset uses a raster tip or artistic dual grain
        val baseTip: Bitmap? = when {
            customBitmap != null -> customBitmap
            preset.tipKind == ArtBrushTipKind.BRISTLE_FAN && preset.dualTextureStrength >= 0.35f -> BrushTextureAtlas.bristleStamp
            preset.tipKind == ArtBrushTipKind.WATERCOLOR_ORGANIC && preset.dualTextureStrength >= 0.40f -> BrushTextureAtlas.wetPigmentStamp
            preset.tipKind == ArtBrushTipKind.SPATTER_STIPPLE && preset.dualTextureStrength >= 0.30f -> BrushTextureAtlas.stippleStamp
            else -> null
        }
        if (baseTip != null) {
            val dual = BrushTextureAtlas.buildDualTextureStamp(baseTip, preset.grainKind, preset.dualTextureStrength)
            BrushTextureAtlas.registerCustomTip(preset.id, dual)
        }
    }

    private fun loadImportedPresetsSync(): List<ArtBrushPreset> {
        if (!importedManifestFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ArtBrushPreset>>(importedManifestFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun resolveFileName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "imported_brush.myb"
    }
}
