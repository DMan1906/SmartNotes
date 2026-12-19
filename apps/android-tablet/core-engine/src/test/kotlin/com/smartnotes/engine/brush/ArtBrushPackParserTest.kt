package com.smartnotes.engine.brush

import com.smartnotes.engine.model.BrushTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArtBrushPackParserTest {

    @Test
    fun parsesMyPaintV3MybJsonAccurately() {
        val mybJson = """
            {
              "version": 3,
              "comment": "David Revoy CC0",
              "settings": {
                "radius_logarithmic": { "base_value": 2.3 },
                "opaque": { "base_value": 0.62 },
                "hardness": { "base_value": 0.45 },
                "smudge": { "base_value": 0.48 },
                "dabs_per_basic_radius": { "base_value": 4.0 },
                "offset_by_random": { "base_value": 0.22 },
                "slow_tracking": { "base_value": 3.0 },
                "elliptical_dab_ratio": { "base_value": 1.6 },
                "elliptical_dab_angle": { "base_value": 42.0 }
              }
            }
        """.trimIndent()

        val preset = ArtBrushPackParser.parseMyPaintMyb("dieterle_oil_glaze.myb", mybJson)
        assertEquals("dieterle oil glaze", preset.name)
        assertEquals(ArtBrushCategory.IMPORTED, preset.category)
        assertTrue(preset.isImported)
        assertEquals(BrushTool.OIL_IMPASTO, preset.mappedTool)
        assertEquals(0.62f, preset.params.opacity, 0.01f)
        assertEquals(0.48f, preset.params.colorMix, 0.01f)
        assertEquals(0.25f, preset.params.spacing, 0.02f)
        assertEquals(42f, preset.params.tipAngleDeg, 0.1f)
        assertTrue(preset.baseWidth > 15f)
    }

    @Test
    fun parsesBinaryGimpV2GbrGrayscaleTip() {
        val nameBytes = "Krita Charcoal Grain\u0000".toByteArray(Charsets.UTF_8)
        val headerSize = 28 + nameBytes.size
        val width = 8
        val height = 8
        val buf = ByteBuffer.allocate(headerSize + width * height).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(headerSize)
        buf.putInt(2) // version 2
        buf.putInt(width)
        buf.putInt(height)
        buf.putInt(1) // 1 bpp grayscale
        buf.put("GIMP".toByteArray(Charsets.US_ASCII))
        buf.putInt(18) // spacing 18%
        buf.put(nameBytes)
        // Center opaque (0 = black ink in GIMP), border transparent (255 = white)
        for (i in 0 until width * height) {
            buf.put(if (i % 2 == 0) 0.toByte() else 255.toByte())
        }

        val (preset, tip) = ArtBrushPackParser.parseGimpGbr("charcoal_grain.gbr", buf.array())
        assertEquals("Krita Charcoal Grain", preset.name)
        assertEquals(ArtBrushTipKind.CUSTOM_RASTER, preset.tipKind)
        assertEquals(8, tip.width)
        assertEquals(8, tip.height)
        assertEquals(0.18f, tip.spacing, 0.01f)
        assertEquals(255, tip.alphaPixels[0].toInt() and 0xFF)
        assertEquals(0, tip.alphaPixels[1].toInt() and 0xFF)
    }

    @Test
    fun parsesPhotoshopAbrV6SampledSection() {
        val out = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        hdr.putShort(6) // version 6
        hdr.putShort(2) // subversion 2
        out.write(hdr.array())

        // 8BIMsamp section with 2 sampled brush entries
        out.write("8BIMsamp".toByteArray(Charsets.US_ASCII))
        val entry1 = ByteArray(12) { 1 }
        val entry2 = ByteArray(16) { 2 }
        val sectionBuf = ByteBuffer.allocate(4 + entry1.size + 4 + entry2.size).order(ByteOrder.BIG_ENDIAN)
        sectionBuf.putInt(entry1.size)
        sectionBuf.put(entry1)
        sectionBuf.putInt(entry2.size)
        sectionBuf.put(entry2)
        val sectionBytes = sectionBuf.array()

        val lenBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(sectionBytes.size)
        out.write(lenBuf.array())
        out.write(sectionBytes)

        val parsed = ArtBrushPackParser.parsePhotoshopAbr("pro_foliage.abr", out.toByteArray())
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].first.name.contains("pro_foliage"))
    }

    @Test
    fun parsesZipBrushPackWithMybAndPngTip() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("soft_pastel.myb"))
            zos.write("""{"version":3,"settings":{"radius_logarithmic":{"base_value":2.0},"opaque":{"base_value":0.8}}}""".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("tips/custom_leaf.png"))
            zos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            zos.closeEntry()
        }

        val parsed = ArtBrushPackParser.parseZipBrushPack("artist_pack.zip", baos.toByteArray())
        assertEquals(2, parsed.size)
        assertTrue(parsed.any { it.first.name == "soft pastel" })
        val pngTip = parsed.firstOrNull { it.first.name == "custom leaf" }
        assertNotNull(pngTip)
        assertNotNull(pngTip?.second?.rawPngBytes)
    }

    @Test
    fun bundledCc0BrushPackAssetsDeserializeOver40Brushes() {
        val assetDir = java.io.File("../app/src/main/assets/brush_packs")
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val files = assetDir.listFiles { f -> f.extension == "json" }?.toList().orEmpty()
        assertTrue("Expected 5 bundled CC0 brush pack JSONs, found ${files.size}", files.size >= 5)
        var total = 0
        for (file in files) {
            val pack = json.decodeFromString<ArtBrushPackFile>(file.readText())
            assertTrue(pack.brushes.isNotEmpty())
            assertEquals("CC0-1.0", pack.license)
            total += pack.brushes.size
        }
        assertTrue("Expected >= 40 open-source art brushes, found $total", total >= 40)
    }
}
