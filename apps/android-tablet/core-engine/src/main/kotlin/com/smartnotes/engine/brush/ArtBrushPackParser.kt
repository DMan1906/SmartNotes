package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BrushTool
import com.smartnotes.engine.model.StrokeBrushParams
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlin.math.exp
import kotlin.math.ln

/**
 * Industry-standard open-source brush format parser supporting:
 * - `.myb` (MyPaint v2/v3 JSON brush definitions)
 * - `.gbr` (GIMP / Krita binary raster brush tips, version 1 & 2, 1-bpp grayscale & 4-bpp RGBA)
 * - `.abr` (Adobe Photoshop brush packs v1/v2 & v6+ `8BIMsamp` descriptor extraction)
 * - `.zip` (Standard brush packs containing `.myb`, `.gbr`, `.abr`, `.png` tips & `.json` metadata)
 */
object ArtBrushPackParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseMyPaintMyb(fileName: String, jsonText: String): ArtBrushPreset {
        val cleanName = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "MyPaint Brush" }
        val root = json.parseToJsonElement(jsonText).jsonObject
        val settings = root["settings"]?.jsonObject ?: root

        fun baseValue(key: String, default: Float): Float {
            val node = settings[key] ?: return default
            return runCatching {
                val obj = node.jsonObject
                obj["base_value"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: default
            }.getOrElse {
                node.jsonPrimitive.doubleOrNull?.toFloat() ?: default
            }
        }

        val radiusLog = baseValue("radius_logarithmic", 2.0f).coerceIn(-1.5f, 4.5f)
        val widthPx = (2f * exp(radiusLog.toDouble()).toFloat()).coerceIn(2f, 110f)
        val opaque = baseValue("opaque", 0.92f).coerceIn(0.08f, 1.0f)
        val hardness = baseValue("hardness", 0.75f).coerceIn(0.05f, 1.0f)
        val smudge = baseValue("smudge", 0.0f).coerceIn(0.0f, 1.0f)
        val dabsPerRadius = baseValue("dabs_per_basic_radius", 3.5f).coerceIn(0.4f, 12f)
        val spacing = (1f / dabsPerRadius).coerceIn(0.08f, 0.75f)
        val scatter = baseValue("offset_by_random", 0.0f).coerceIn(0.0f, 1.0f)
        val slowTracking = baseValue("slow_tracking", 1.2f).coerceIn(0.0f, 10.0f)
        val stabilizer = (slowTracking / 10f).coerceIn(0.05f, 0.85f)
        val dabRatio = baseValue("elliptical_dab_ratio", 1.0f).coerceIn(1.0f, 10.0f)
        val dabAngle = baseValue("elliptical_dab_angle", 35f).coerceIn(0f, 180f)
        val speedOpacity = baseValue("opaque_multiply", 0.0f)

        val mappedTool = when {
            smudge >= 0.55f && opaque < 0.35f -> BrushTool.SMUDGE_BLEND
            smudge >= 0.35f -> BrushTool.OIL_IMPASTO
            hardness < 0.38f && opaque < 0.65f -> BrushTool.AIRBRUSH
            dabRatio >= 2.2f -> BrushTool.GOUACHE_FLAT
            scatter >= 0.45f -> BrushTool.CHARCOAL_PENCIL
            opaque <= 0.55f -> BrushTool.WATERCOLOR_BRUSH
            else -> BrushTool.SUMI_INK_BRUSH
        }

        val tipKind = when {
            smudge >= 0.35f -> ArtBrushTipKind.BRISTLE_FAN
            dabRatio >= 2.2f -> ArtBrushTipKind.FLAT_CHISEL
            scatter >= 0.45f -> ArtBrushTipKind.CHARCOAL_CHALK
            opaque <= 0.55f -> ArtBrushTipKind.WATERCOLOR_ORGANIC
            else -> ArtBrushTipKind.ROUND_SOFT
        }

        val category = if (smudge >= 0.55f && opaque < 0.35f) ArtBrushCategory.IMPORTED else ArtBrushCategory.IMPORTED
        val id = "imp_myb_${sanitizeId(cleanName)}_${Math.abs(jsonText.hashCode()) % 10000}"

        return ArtBrushPreset(
            id = id,
            name = cleanName.replace('_', ' '),
            packName = "Importate (.myb)",
            author = root["comment"]?.jsonPrimitive?.content?.take(36) ?: "MyPaint Import",
            license = "Imported",
            category = category,
            mappedTool = mappedTool,
            tipKind = tipKind,
            grainKind = if (scatter > 0.25f) "charcoal" else if (opaque < 0.6f) "cold_press" else "canvas",
            dualTextureStrength = (0.18f + scatter * 0.45f + (1f - hardness) * 0.2f).coerceIn(0.1f, 0.85f),
            barrelRollRotation = dabRatio > 1.2f,
            baseWidth = widthPx,
            params = StrokeBrushParams(
                brushId = id,
                opacity = opaque,
                pressureSensitivity = if (speedOpacity > 0f) 0.82f else 0.72f,
                tiltSensitivity = if (dabRatio > 1.3f) 0.70f else 0.45f,
                tipSize = widthPx,
                wetness = if (opaque < 0.6f) 0.72f else smudge * 0.6f,
                softness = (1f - hardness).coerceIn(0.05f, 0.95f),
                grain = if (scatter > 0.2f) 0.55f else 0.25f,
                tipAngleDeg = dabAngle,
                flow = opaque.coerceIn(0.25f, 1.0f),
                stabilizer = stabilizer,
                colorMix = smudge,
                taperStart = 0.20f,
                taperEnd = 0.35f,
                spacing = spacing,
                scatter = scatter,
            ),
            isImported = true,
        )
    }

    /**
     * Parses a binary GIMP / Krita `.gbr` brush tip file (v1 & v2).
     * Spec: https://gitlab.gnome.org/GNOME/gimp/-/blob/master/devel-docs/gbr.txt
     */
    fun parseGimpGbr(fileName: String, bytes: ByteArray): Pair<ArtBrushPreset, DecodedRasterBrushTip> {
        require(bytes.size >= 24) { "Fișier .gbr prea mic sau corupt (${bytes.size} bytes)." }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val headerSize = buf.int
        val version = buf.int
        val width = buf.int
        val height = buf.int
        val bytesPerPixel = buf.int

        require(headerSize in 20..bytes.size) { "Header .gbr invalid (headerSize=$headerSize)." }
        require(version == 1 || version == 2) { "Versiune .gbr nesuportată ($version)." }
        require(width in 1..2048 && height in 1..2048) { "Dimensiuni .gbr invalide (${width}x${height})." }
        require(bytesPerPixel == 1 || bytesPerPixel == 4) { "Format pixeli .gbr nesuportat (bpp=$bytesPerPixel)." }

        var spacingInt = 20
        val nameStart: Int
        if (version == 2) {
            require(bytes.size >= 28) { "Header .gbr v2 incomplet." }
            val magicBytes = ByteArray(4)
            buf.get(magicBytes)
            val magic = String(magicBytes, Charsets.US_ASCII)
            require(magic == "GIMP") { "Semnătură .gbr invalidă ('$magic', așteptat 'GIMP')." }
            spacingInt = buf.int.coerceIn(1, 500)
            nameStart = 28
        } else {
            nameStart = 20
        }

        val rawNameLen = (headerSize - nameStart).coerceAtLeast(0)
        val parsedName = if (rawNameLen > 0) {
            String(bytes, nameStart, rawNameLen, Charsets.UTF_8).trimEnd('\u0000').trim()
        } else {
            ""
        }
        val brushName = parsedName.ifBlank {
            fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "GIMP Brush" }
        }

        val expectedPixelBytes = width * height * bytesPerPixel
        require(bytes.size >= headerSize + expectedPixelBytes) {
            "Date pixeli .gbr trunchiate (${bytes.size - headerSize} < $expectedPixelBytes)."
        }

        val alphaPixels = ByteArray(width * height)
        var offset = headerSize
        if (bytesPerPixel == 1) {
            // In GIMP 1-bpp grayscale brushes, 0 = black (opaque ink) and 255 = white (transparent)
            for (i in 0 until width * height) {
                val gray = bytes[offset++].toInt() and 0xFF
                alphaPixels[i] = (255 - gray).coerceIn(0, 255).toByte()
            }
        } else {
            // 4-bpp RGBA: alpha channel is byte +3
            for (i in 0 until width * height) {
                val a = bytes[offset + 3].toInt() and 0xFF
                alphaPixels[i] = a.toByte()
                offset += 4
            }
        }

        val spacingNorm = (spacingInt / 100f).coerceIn(0.08f, 0.65f)
        val tip = DecodedRasterBrushTip(
            name = brushName,
            width = width,
            height = height,
            alphaPixels = alphaPixels,
            spacing = spacingNorm,
        )
        val id = "imp_gbr_${sanitizeId(brushName)}_${Math.abs(bytes.contentHashCode()) % 10000}"
        val baseW = maxOf(width, height).toFloat().coerceIn(8f, 96f)

        val preset = ArtBrushPreset(
            id = id,
            name = brushName,
            packName = "Importate (.gbr)",
            author = "GIMP / Krita Import",
            license = "Imported",
            category = ArtBrushCategory.IMPORTED,
            mappedTool = BrushTool.OIL_IMPASTO,
            tipKind = ArtBrushTipKind.CUSTOM_RASTER,
            grainKind = "cold_press",
            dualTextureStrength = 0.25f,
            barrelRollRotation = true,
            baseWidth = baseW,
            params = StrokeBrushParams(
                brushId = id,
                opacity = 0.92f,
                pressureSensitivity = 0.78f,
                tiltSensitivity = 0.55f,
                tipSize = baseW,
                wetness = 0.25f,
                softness = 0.20f,
                grain = 0.30f,
                flow = 0.88f,
                stabilizer = 0.25f,
                spacing = spacingNorm,
                scatter = 0.05f,
            ),
            isImported = true,
            customTipFile = "$id.png",
        )
        return preset to tip
    }

    /**
     * Parses basic Adobe Photoshop `.abr` packs (v1/v2 sampled brushes and v6+ `8BIMsamp` headers).
     * Extracts individual brush entries safely without native Adobe dependencies.
     */
    fun parsePhotoshopAbr(fileName: String, bytes: ByteArray): List<Pair<ArtBrushPreset, DecodedRasterBrushTip?>> {
        require(bytes.size >= 4) { "Fișier .abr prea mic sau corupt." }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = buf.short.toInt() and 0xFFFF
        val countOrSub = buf.short.toInt() and 0xFFFF
        val baseName = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "ABR Brush" }

        require(version in 1..10) { "Header .abr nerecunoscut (version=$version)." }

        val results = mutableListOf<Pair<ArtBrushPreset, DecodedRasterBrushTip?>>()

        if (version == 1 || version == 2) {
            val count = countOrSub.coerceIn(1, 40)
            for (idx in 0 until count) {
                if (buf.remaining() < 6) break
                val brushType = buf.short.toInt() and 0xFFFF
                val blockSize = buf.int
                if (blockSize <= 0 || blockSize > buf.remaining()) break
                val blockEnd = buf.position() + blockSize

                var tip: DecodedRasterBrushTip? = null
                var brushTitle = "$baseName #${idx + 1}"
                if (brushType == 2 && blockSize > 32) {
                    // Sampled brush: skip misc(4) + spacing(2)
                    buf.position(buf.position() + 4)
                    val spacingInt = (buf.short.toInt() and 0xFFFF).coerceIn(5, 200)
                    if (version == 2 && buf.remaining() >= 4) {
                        val nameChars = buf.int.coerceIn(0, 64)
                        if (nameChars > 0 && buf.remaining() >= nameChars * 2) {
                            val sb = StringBuilder()
                            for (c in 0 until nameChars) {
                                val ch = buf.short.toInt().toChar()
                                if (ch != '\u0000') sb.append(ch)
                            }
                            if (sb.isNotBlank()) brushTitle = sb.toString().trim()
                        }
                    }
                    if (buf.remaining() >= 24) {
                        val antialias = buf.get()
                        val boundsTop = buf.short.toInt()
                        val boundsLeft = buf.short.toInt()
                        val boundsBottom = buf.short.toInt()
                        val boundsRight = buf.short.toInt()
                        val top = buf.int
                        val left = buf.int
                        val bottom = buf.int
                        val right = buf.int
                        val depth = if (buf.remaining() >= 2) buf.short.toInt() else 8
                        val compression = if (buf.remaining() >= 1) buf.get().toInt() else 0
                        val w = (right - left).coerceIn(1, 512)
                        val h = (bottom - top).coerceIn(1, 512)
                        if (depth == 8 && compression == 0 && buf.remaining() >= w * h) {
                            val alpha = ByteArray(w * h)
                            buf.get(alpha)
                            tip = DecodedRasterBrushTip(
                                name = brushTitle,
                                width = w,
                                height = h,
                                alphaPixels = alpha,
                                spacing = (spacingInt / 100f).coerceIn(0.10f, 0.55f),
                            )
                        }
                    }
                }
                buf.position(blockEnd)
                val id = "imp_abr_${sanitizeId(brushTitle)}_${idx}_${Math.abs(bytes.size)}"
                val preset = ArtBrushPreset(
                    id = id,
                    name = brushTitle,
                    packName = "Importate (.abr)",
                    author = "Photoshop ABR Import",
                    license = "Imported",
                    category = ArtBrushCategory.IMPORTED,
                    mappedTool = if (tip != null) BrushTool.OIL_IMPASTO else BrushTool.AIRBRUSH,
                    tipKind = if (tip != null) ArtBrushTipKind.CUSTOM_RASTER else ArtBrushTipKind.BRISTLE_FAN,
                    grainKind = "canvas",
                    dualTextureStrength = 0.30f,
                    baseWidth = (tip?.let { maxOf(it.width, it.height).toFloat() } ?: 22f).coerceIn(8f, 90f),
                    params = StrokeBrushParams(
                        brushId = id,
                        opacity = 0.88f,
                        pressureSensitivity = 0.78f,
                        tiltSensitivity = 0.50f,
                        tipSize = 22f,
                        softness = 0.25f,
                        grain = 0.32f,
                        flow = 0.85f,
                        spacing = tip?.spacing ?: 0.18f,
                    ),
                    isImported = true,
                    customTipFile = tip?.let { "$id.png" },
                )
                results += preset to tip
            }
        } else {
            // ABR v6+: scan for `8BIMsamp` chunks and count individual sampled brushes
            var foundSamp = 0
            for (i in 0 until (bytes.size - 8)) {
                if (bytes[i] == '8'.code.toByte() &&
                    bytes[i + 1] == 'B'.code.toByte() &&
                    bytes[i + 2] == 'I'.code.toByte() &&
                    bytes[i + 3] == 'M'.code.toByte()
                ) {
                    val tag = String(bytes, i + 4, 4, Charsets.US_ASCII)
                    if (tag == "samp" && i + 12 <= bytes.size) {
                        val sectionLen = ByteBuffer.wrap(bytes, i + 8, 4).order(ByteOrder.BIG_ENDIAN).int
                        val sectionStart = i + 12
                        val sectionEnd = (sectionStart + sectionLen).coerceAtMost(bytes.size)
                        var pos = sectionStart
                        while (pos + 4 < sectionEnd && results.size < 24) {
                            val entryLen = ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.BIG_ENDIAN).int
                            pos += 4
                            if (entryLen <= 0 || pos + entryLen > sectionEnd) break
                            foundSamp++
                            val title = "$baseName Tip #$foundSamp"
                            val id = "imp_abr6_${sanitizeId(baseName)}_${foundSamp}"
                            val preset = ArtBrushPreset(
                                id = id,
                                name = title,
                                packName = "Importate (.abr)",
                                author = "Photoshop ABR v$version",
                                license = "Imported",
                                category = ArtBrushCategory.IMPORTED,
                                mappedTool = BrushTool.OIL_IMPASTO,
                                tipKind = ArtBrushTipKind.BRISTLE_FAN,
                                grainKind = "canvas",
                                dualTextureStrength = 0.35f,
                                baseWidth = (18f + (foundSamp % 5) * 6f),
                                params = StrokeBrushParams(
                                    brushId = id,
                                    opacity = 0.88f,
                                    pressureSensitivity = 0.78f,
                                    tiltSensitivity = 0.55f,
                                    softness = 0.25f,
                                    grain = 0.35f,
                                    flow = 0.85f,
                                    spacing = 0.18f,
                                ),
                                isImported = true,
                            )
                            results += preset to null
                            // Pad to 4-byte boundary as per ABR v6 spec
                            val padded = ((entryLen + 3) / 4) * 4
                            pos += padded
                        }
                    }
                }
            }
        }

        if (results.isEmpty()) {
            val id = "imp_abr_${sanitizeId(baseName)}_${Math.abs(bytes.contentHashCode()) % 10000}"
            results += ArtBrushPreset(
                id = id,
                name = baseName,
                packName = "Importate (.abr)",
                author = "Photoshop ABR Import",
                license = "Imported",
                category = ArtBrushCategory.IMPORTED,
                mappedTool = BrushTool.OIL_IMPASTO,
                tipKind = ArtBrushTipKind.BRISTLE_FAN,
                grainKind = "canvas",
                baseWidth = 24f,
                params = StrokeBrushParams(brushId = id, opacity = 0.88f, pressureSensitivity = 0.75f, grain = 0.3f),
                isImported = true,
            ) to null
        }

        return results
    }

    /**
     * Parses a `.zip` brush pack containing `.myb`, `.gbr`, `.abr`, `.json`, or `.png` tip files.
     */
    fun parseZipBrushPack(fileName: String, zipBytes: ByteArray): List<Pair<ArtBrushPreset, DecodedRasterBrushTip?>> {
        val results = mutableListOf<Pair<ArtBrushPreset, DecodedRasterBrushTip?>>()
        val pngEntries = LinkedHashMap<String, ByteArray>()
        var packMetadataJson: JsonObject? = null

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val lower = entry.name.lowercase()
                    val data = zis.readBytes()
                    when {
                        lower.endsWith(".myb") -> {
                            runCatching {
                                results += parseMyPaintMyb(entry.name, data.toString(Charsets.UTF_8)) to null
                            }
                        }
                        lower.endsWith(".gbr") -> {
                            runCatching {
                                results += parseGimpGbr(entry.name, data)
                            }
                        }
                        lower.endsWith(".abr") -> {
                            runCatching {
                                results += parsePhotoshopAbr(entry.name, data)
                            }
                        }
                        lower.endsWith(".json") -> {
                            runCatching {
                                val text = data.toString(Charsets.UTF_8)
                                val pack = json.decodeFromString<ArtBrushPackFile>(text)
                                pack.brushes.forEach { b ->
                                    results += b.copy(
                                        category = ArtBrushCategory.IMPORTED,
                                        isImported = true,
                                    ) to null
                                }
                            }.onFailure {
                                runCatching {
                                    packMetadataJson = json.parseToJsonElement(data.toString(Charsets.UTF_8)).jsonObject
                                }
                            }
                        }
                        lower.endsWith(".png") -> {
                            pngEntries[entry.name] = data
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        // Convert standalone PNG brush tips inside the ZIP into custom raster brush presets
        val packBase = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "ZIP Pack" }
        val metaSpacing = packMetadataJson?.get("spacing")?.jsonPrimitive?.doubleOrNull?.toFloat()?.coerceIn(0.08f, 0.6f) ?: 0.18f
        val metaOpacity = packMetadataJson?.get("opacity")?.jsonPrimitive?.doubleOrNull?.toFloat()?.coerceIn(0.15f, 1.0f) ?: 0.90f
        for ((entryName, pngBytes) in pngEntries) {
            // Skip preview thumbnails if pack already parsed brushes
            if (entryName.lowercase().contains("preview") || entryName.lowercase().contains("icon")) continue
            val tipName = entryName.substringAfterLast('/').substringBeforeLast('.').ifBlank { packBase }
            val id = "imp_zip_${sanitizeId(tipName)}_${Math.abs(pngBytes.contentHashCode()) % 10000}"
            val tip = DecodedRasterBrushTip(
                name = tipName,
                width = 0,
                height = 0,
                alphaPixels = ByteArray(0),
                spacing = metaSpacing,
                rawPngBytes = pngBytes,
            )
            val preset = ArtBrushPreset(
                id = id,
                name = tipName.replace('_', ' '),
                packName = "Importate ($packBase)",
                author = "ZIP Brush Pack",
                license = "Imported",
                category = ArtBrushCategory.IMPORTED,
                mappedTool = BrushTool.OIL_IMPASTO,
                tipKind = ArtBrushTipKind.CUSTOM_RASTER,
                grainKind = "cold_press",
                dualTextureStrength = 0.25f,
                baseWidth = 26f,
                params = StrokeBrushParams(
                    brushId = id,
                    opacity = metaOpacity,
                    pressureSensitivity = 0.78f,
                    tiltSensitivity = 0.55f,
                    tipSize = 26f,
                    flow = 0.88f,
                    spacing = metaSpacing,
                ),
                isImported = true,
                customTipFile = "$id.png",
            )
            results += preset to tip
        }

        require(results.isNotEmpty()) {
            "Arhiva ZIP nu conține fișiere de brush valide (.myb, .gbr, .abr, .png sau .json)."
        }
        return results
    }

    private fun sanitizeId(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24).ifBlank { "brush" }
}
