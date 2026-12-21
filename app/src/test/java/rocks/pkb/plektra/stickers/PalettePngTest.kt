package rocks.pkb.plektra.stickers

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Inflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PalettePngTest {

    private class Decoded(val width: Int, val height: Int, val chunks: List<String>, val argb: IntArray)

    /** Just enough of a PNG reader for colour type 3, filter 0, with CRC checks. */
    private fun decode(png: ByteArray): Decoded {
        fun u32(i: Int) = ((png[i].toInt() and 0xFF) shl 24) or ((png[i + 1].toInt() and 0xFF) shl 16) or
            ((png[i + 2].toInt() and 0xFF) shl 8) or (png[i + 3].toInt() and 0xFF)
        var pos = 8
        var width = 0
        var height = 0
        var plte = ByteArray(0)
        var trns = ByteArray(0)
        val idat = ByteArrayOutputStream()
        val chunks = mutableListOf<String>()
        while (pos < png.size) {
            val length = u32(pos)
            val type = String(png, pos + 4, 4, Charsets.US_ASCII)
            val data = png.copyOfRange(pos + 8, pos + 8 + length)
            val crc = CRC32().apply { update(png, pos + 4, 4 + length) }
            assertEquals("CRC $type", crc.value.toInt(), u32(pos + 8 + length))
            chunks += type
            when (type) {
                "IHDR" -> {
                    width = u32(pos + 8)
                    height = u32(pos + 12)
                    assertEquals(8, data[8].toInt())
                    assertEquals(3, data[9].toInt())
                }
                "PLTE" -> plte = data
                "tRNS" -> trns = data
                "IDAT" -> idat.write(data)
            }
            pos += 12 + length
        }
        val raw = ByteArray(height * (width + 1))
        Inflater().apply { setInput(idat.toByteArray()); inflate(raw); end() }
        val argb = IntArray(width * height) { i ->
            val y = i / width
            assertEquals(0, raw[y * (width + 1)].toInt())
            val index = raw[y * (width + 1) + 1 + i % width].toInt() and 0xFF
            val alpha = if (index < trns.size) trns[index].toInt() and 0xFF else 255
            (alpha shl 24) or ((plte[index * 3].toInt() and 0xFF) shl 16) or
                ((plte[index * 3 + 1].toInt() and 0xFF) shl 8) or (plte[index * 3 + 2].toInt() and 0xFF)
        }
        return Decoded(width, height, chunks, argb)
    }

    @Test
    fun `a few colours come back exactly, with the chunks Gboard uses`() {
        val red = 0xFFFF0000.toInt()
        val halfBlue = 0x800000FF.toInt()
        val pixels = intArrayOf(0, red, halfBlue, red, 0x05FFFFFF, red)
        val decoded = decode(PalettePng.encode(pixels, 3, 2))
        assertEquals(listOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND"), decoded.chunks)
        assertEquals(3, decoded.width)
        assertEquals(2, decoded.height)
        val expected = intArrayOf(0, red, halfBlue, red, 0, red)
        assertEquals(expected.toList(), decoded.argb.toList())
    }

    @Test
    fun `many colours stay close and transparency stays where it was`() {
        val width = 64
        val height = 48
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            if (x < 8) 0 else (0xFF shl 24) or ((x * 4) shl 16) or ((y * 5) shl 8) or ((x + y) and 0xFF)
        }
        val decoded = decode(PalettePng.encode(pixels, width, height))
        var worst = 0
        pixels.indices.forEach { i ->
            val a = pixels[i]
            val b = decoded.argb[i]
            if ((a ushr 24) == 0) {
                assertEquals(0, b ushr 24)
            } else {
                assertEquals(255, b ushr 24)
                for (shift in intArrayOf(0, 8, 16)) {
                    worst = maxOf(worst, kotlin.math.abs(((a shr shift) and 0xFF) - ((b shr shift) and 0xFF)))
                }
            }
        }
        assertTrue("worst channel error $worst", worst <= 24)
    }

    @Test
    fun `the inspector sees a palette png like Gboard's`() {
        val lines = StickerFileInspector.describe(PalettePng.encode(intArrayOf(0, -1, -1, 0), 2, 2))
        assertTrue(lines.joinToString("\n"), lines.any { it == "IHDR: 2×2, bit depth 8, color type 3 (bảng màu), interlace 0" })
        assertTrue(lines.any { it.startsWith("Chunk PNG: IHDR(13) PLTE(6) tRNS(1) IDAT(") && it.endsWith("IEND(0)") })
    }

    @Test
    fun `the palette png keeps to the colour limit`() {
        val pixels = IntArray(64 * 64) { i -> (0xFF shl 24) or (i * 2654435761L).toInt().and(0xFFFFFF) }
        assertEquals(256, PalettePng.colourCount(PalettePng.encode(pixels, 64, 64)))
        assertEquals(24, PalettePng.colourCount(PalettePng.encode(pixels, 64, 64, 24)))
        assertTrue(PalettePng.encode(pixels, 64, 64, 24).size < PalettePng.encode(pixels, 64, 64).size)
    }
}

