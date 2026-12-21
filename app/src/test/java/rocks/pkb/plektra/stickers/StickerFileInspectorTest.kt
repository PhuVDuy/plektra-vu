package rocks.pkb.plektra.stickers

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerFileInspectorTest {

    private fun ByteArrayOutputStream.u32be(v: Int) = apply { write(v ushr 24); write(v ushr 16 and 0xFF); write(v ushr 8 and 0xFF); write(v and 0xFF) }
    private fun ByteArrayOutputStream.u32le(v: Int) = apply { write(v and 0xFF); write(v ushr 8 and 0xFF); write(v ushr 16 and 0xFF); write(v ushr 24) }
    private fun ByteArrayOutputStream.ascii(s: String) = apply { write(s.toByteArray(Charsets.US_ASCII)) }

    private fun pngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.u32be(data.size).ascii(type).write(data)
        out.u32be(0) // CRC is not checked
    }

    private fun png(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteArrayOutputStream().u32be(512).u32be(300).apply { write(8); write(6); write(0); write(0); write(0) }
        pngChunk(out, "IHDR", ihdr.toByteArray())
        pngChunk(out, "sRGB", byteArrayOf(0))
        pngChunk(out, "iCCP", "sRGB profile".toByteArray() + byteArrayOf(0, 0, 1, 2))
        pngChunk(out, "IDAT", ByteArray(10))
        pngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test
    fun `png chunks are listed in order with their details`() {
        val lines = StickerFileInspector.describe(png())
        assertTrue(lines[0], lines[0].startsWith("Định dạng thật: PNG"))
        assertTrue(lines.any { it == "IHDR: 512×300, bit depth 8, color type 6 (RGBA), interlace 0" })
        assertTrue(lines.any { it == "sRGB: rendering intent 0" })
        assertTrue(lines.any { it == "iCCP: profile \"sRGB profile\"" })
        assertTrue(lines.any { it == "Chunk PNG: IHDR(13) sRGB(1) iCCP(16) IDAT(10) IEND(0)" })
    }

    @Test
    fun `webp lossless with an extended header shows its flags and alpha bit`() {
        val vp8x = ByteArrayOutputStream().apply {
            write(0x10); write(0); write(0); write(0) // alpha flag
            write(511 and 0xFF); write(511 shr 8); write(0) // canvas width - 1
            write(255); write(0); write(0) // canvas height - 1
        }.toByteArray()
        // VP8L: signature, then width-1 = 511, height-1 = 255, alpha_is_used = 1, version 0.
        val bits = 511 or (255 shl 14) or (1 shl 28)
        val vp8l = ByteArrayOutputStream().apply { write(0x2F) }.u32le(bits).apply { write(ByteArray(3)) }.toByteArray()
        val body = ByteArrayOutputStream().ascii("WEBP")
            .ascii("VP8X").u32le(vp8x.size).apply { write(vp8x) }
            .ascii("VP8L").u32le(vp8l.size).apply { write(vp8l); write(0) }
            .toByteArray()
        val webp = ByteArrayOutputStream().ascii("RIFF").u32le(body.size).apply { write(body) }.toByteArray()

        val lines = StickerFileInspector.describe(webp)
        assertTrue(lines[0], lines[0].startsWith("Định dạng thật: WebP"))
        assertTrue(lines.joinToString("\n"), lines.any { it == "VP8X: cờ 0x10 (alpha), canvas 512×256" })
        assertTrue(lines.joinToString("\n"), lines.any { it == "VP8L (lossless): 512×256, alpha_is_used 1, version 0" })
        assertTrue(lines.any { it == "Chunk WebP: VP8X(10) VP8L(8)" })
    }

    @Test
    fun `a still gif reports its transparent colour`() {
        val gif = StillGif.encode(intArrayOf(0, -1, -1, 0), 2, 2)
        assertTrue(StickerFileInspector.describe(gif).any { it == "GIF 89a: 2×2, 1 khung, màu trong suốt: có" })
    }

    @Test
    fun `unknown and broken files do not throw`() {
        assertEquals("Định dạng thật: không rõ · 3 byte", StickerFileInspector.describe(byteArrayOf(1, 2, 3))[0])
        val cut = png().copyOf(30)
        assertTrue(StickerFileInspector.describe(cut).any { it.startsWith("Chunk PNG:") })
    }

    @Test
    fun `pixels report padding around the subject and transparency`() {
        val w = 4
        val h = 3
        val argb = IntArray(w * h)
        argb[1 * w + 1] = 0xFFFF0000.toInt()
        argb[1 * w + 2] = 0x80FF0000.toInt()
        val report = StickerFileInspector.pixels(argb, w, h)
        assertArrayEquals(intArrayOf(1, 1, 2, 1), report.subject)
        assertEquals(10f / 12, report.clearShare, 1e-6f)
        assertEquals(1f / 12, report.partlyClearShare, 1e-6f)
        assertTrue(report.lines().any { it == "Chủ thể: 2×1 tại (1,1); đệm trong suốt trái 1, trên 1, phải 1, dưới 1 px" })
        assertTrue(report.lines()[0].contains("KHÔNG vuông"))
        assertNull(StickerFileInspector.pixels(IntArray(4), 2, 2).subject)
    }

    @Test
    fun `a sticker is fitted into the middle of the square`() {
        assertArrayEquals(intArrayOf(120, 0, 272, 512), StickerFormats.squarePlacement(203, 382))
        assertArrayEquals(intArrayOf(0, 128, 512, 256), StickerFormats.squarePlacement(400, 200))
        assertArrayEquals(intArrayOf(0, 0, 512, 512), StickerFormats.squarePlacement(100, 100))
    }
}
