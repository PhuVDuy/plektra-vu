package rocks.pkb.plektra.stickers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StillGifTest {

    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val clear = 0x00000000
    private val halfClear = 0x40FFFFFF

    @Test
    fun `transparent pixels use the transparent colour and the rest their own`() {
        val pixels = intArrayOf(red, clear, blue, halfClear, red, blue)
        val gif = StillGif.encode(pixels, 3, 2)

        assertEquals("GIF89a", String(gif, 0, 6, Charsets.US_ASCII))
        assertEquals(3 to 2, GifScaler.size(gif))
        assertEquals(0x3B, gif.last().toInt() and 0xFF)
        val frame = GifScaler.frames(gif).single()
        val indices = frame.indices.map { it.toInt() and 0xFF }
        assertEquals(255, indices[1])
        assertEquals(255, indices[3])
        assertEquals(indices[0], indices[4])
        assertEquals(indices[2], indices[5])
        assertTrue(indices[0] != indices[2] && indices[0] < 255 && indices[2] < 255)
        // Graphic control extension marks index 255 transparent.
        val gce = (0 until gif.size - 7).first { gif[it] == 0x21.toByte() && gif[it + 1] == 0xF9.toByte() }
        assertEquals(1, gif[gce + 3].toInt() and 1)
        assertEquals(255, gif[gce + 6].toInt() and 0xFF)
    }

    @Test
    fun `a picture with many colours keeps at most 255 and still decodes`() {
        val width = 64
        val pixels = IntArray(width * width) { i -> (0xFF shl 24) or (i * 2654435761L).toInt().and(0xFFFFFF) }
        val palette = StillGif.palette(pixels)
        assertEquals(255, palette.size)
        val frame = GifScaler.frames(StillGif.encode(pixels, width, width)).single()
        assertEquals(width * width, frame.indices.size)
        assertTrue(frame.indices.none { (it.toInt() and 0xFF) == 255 })
    }

    @Test
    fun `a fully transparent picture still makes a valid gif`() {
        val frame = GifScaler.frames(StillGif.encode(IntArray(16), 4, 4)).single()
        assertArrayEquals(ByteArray(16) { 255.toByte() }, frame.indices)
    }
}
