package rocks.pkb.plektra.stickers

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GifScalerTest {

    /** 20 x 17, interlaced, made by Pillow; pixel (x, y) has index ((3x + 5y) / 4) % 4. */
    private val interlaced = Base64.getDecoder().decode(
        "R0lGODdhFAARAIcAAP8AAAD/AAAA/////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACwAAAAAFAARAEAIaAABAAggYMCAgQIKDiR4EGHCgwEYCmQI8aFAhAYdQpSIMKJCjBUVejQYcuNHihgnFiy58KPJhigJigygsSXMlQ5jWhyp0qDMlz1LsuQJUuNQjiiL/rQZtOlSolBxPkWKVOrOqSetigwIADs="
    )

    /** 30 x 24, three frames of a growing red disc (100, 200, 300 ms), looping, made by Pillow. */
    private val animated = Base64.getDecoder().decode(
        "R0lGODlhHgAYAIEAAAAAAP8AAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQJCgAAACwAAAAAHgAYAAAIRQABCBxIsKDBgwgTKlzIsKHDhxAjSpxIkWGAixgDVASQsSPFjiAngvQocWRGkSYvoky50mTLkR9dVoS5sabNmzhz6nwYEAAh+QQJFAAAACwAAAAAHgAYAIEAAAD/MgAAAAAAAAAITwABCBxIsKDBgwgTKlzIsKHDhxAjJgxAsWIAiQMtaqQocaPHiB43Qgz50SFJkSZPWnyocmXKlhdftmQJM6ZMkiBn5sSJEUDJnkCDCh2KMSAAIfkECR4AAAAsAAAAAB4AGACBAAAA/2QAAAAAAAAACFYAAQgcSLCgwYMIEypcyLChwgAQI0Z0aFCiRYgUBV7ciNEhx40eP4JcKPIjyZIjE6JMiXDlxZMuJz6MKVMlzY42b8KkyVBnw5gUgWYsmZGgyaJIk1IMCAA7"
    )

    private fun expectedInterlaced(x: Int, y: Int) = ((x * 3 + y * 5) / 4) % 4

    @Test
    fun `reads the canvas size`() {
        assertEquals(20 to 17, GifScaler.size(interlaced))
        assertEquals(30 to 24, GifScaler.size(animated))
        assertEquals(null, GifScaler.size("not a gif".toByteArray()))
    }

    @Test
    fun `decodes an interlaced frame like Pillow does`() {
        val frame = GifScaler.frames(interlaced).single()
        assertEquals(20, frame.width)
        assertEquals(17, frame.height)
        for (y in 0 until 17) for (x in 0 until 20) {
            assertEquals("pixel $x,$y", expectedInterlaced(x, y), frame.indices[y * 20 + x].toInt())
        }
    }

    @Test
    fun `small gifs are kept as they are`() {
        assertSame(animated, GifScaler.fitWithin(animated, 512))
    }

    @Test
    fun `scaling halves every frame and keeps the frames and timing`() {
        val scaled = GifScaler.fitWithin(animated, 15)
        assertEquals(15 to 12, GifScaler.size(scaled))
        val before = GifScaler.frames(animated)
        val after = GifScaler.frames(scaled)
        assertEquals(before.size, after.size)
        for ((b, a) in before.zip(after)) {
            assertEquals(b.left / 2, a.left)
            assertEquals(b.top / 2, a.top)
            assertEquals((b.width + 1) / 2, a.width)
            for (y in 0 until a.height) for (x in 0 until a.width) {
                val sx = minOf(x * 2 + 1, b.width - 1)
                val sy = minOf(y * 2 + 1, b.height - 1)
                assertEquals(b.indices[sy * b.width + sx], a.indices[y * a.width + x])
            }
            assertArrayEquals(b.localPalette, a.localPalette)
        }
        // Delays and the loop block are copied unchanged.
        assertEquals(count(animated, NETSCAPE), count(scaled, NETSCAPE))
        assertEquals(3, count(scaled, byteArrayOf(0x21, 0xF9.toByte(), 0x04)))
        dump("animated-15.gif", scaled)
    }

    @Test
    fun `scaling an interlaced gif writes it de-interlaced`() {
        val scaled = GifScaler.fitWithin(interlaced, 10)
        assertEquals(10 to 9, GifScaler.size(scaled))
        val frame = GifScaler.frames(scaled).single()
        assertEquals(0, frame.packed and 0x40)
        for (y in 0 until 9) for (x in 0 until 10) {
            val sx = minOf(((x + 0.5) * 2).toInt(), 19)
            val sy = minOf(((y + 0.5) / (9.0 / 17)).toInt(), 16)
            assertEquals("pixel $x,$y", expectedInterlaced(sx, sy), frame.indices[y * 10 + x].toInt())
        }
        dump("interlaced-10.gif", scaled)
    }

    @Test
    fun `lzw round trips data that fills the code table several times`() {
        val random = Random(42)
        for (minCodeSize in listOf(2, 4, 8)) {
            val limit = 1 shl minCodeSize
            // Random noise grows the table fastest; runs exercise long entries.
            val data = ByteArray(120_000) { i -> if (i % 5000 < 2500) random.nextInt(limit).toByte() else (i / 700 % limit).toByte() }
            val encoded = GifScaler.Lzw.encode(data, minCodeSize)
            assertArrayEquals("min code size $minCodeSize", data, GifScaler.Lzw.decode(encoded, minCodeSize, data.size))
        }
    }

    @Test
    fun `a large generated gif shrinks to 512 and stays readable`() {
        val width = 1200
        val height = 900
        val pixels = ByteArray(width * height) { i -> (((i % width) / 40 + (i / width) / 30) % 16).toByte() }
        val gif = buildGif(width, height, pixels, minCodeSize = 4, frames = 2)
        val scaled = GifScaler.fitWithin(gif, 512)
        assertEquals(512 to 384, GifScaler.size(scaled))
        val frames = GifScaler.frames(scaled)
        assertEquals(2, frames.size)
        assertTrue(frames.all { it.width == 512 && it.height == 384 })
        assertTrue(scaled.size < gif.size)
        dump("generated-512.gif", scaled)
    }

    private val NETSCAPE = "NETSCAPE2.0".toByteArray()

    private fun count(haystack: ByteArray, needle: ByteArray): Int =
        (0..haystack.size - needle.size).count { start -> needle.indices.all { haystack[start + it] == needle[it] } }

    private fun buildGif(width: Int, height: Int, pixels: ByteArray, minCodeSize: Int, frames: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xFF); out.write(v shr 8) }
        out.write("GIF89a".toByteArray())
        u16(width); u16(height)
        out.write(0x80 or (minCodeSize - 1)); out.write(0); out.write(0)
        repeat(1 shl minCodeSize) { out.write(it * 16); out.write(255 - it * 16); out.write(it * 8) }
        repeat(frames) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0))
            out.write(0x2C); u16(0); u16(0); u16(width); u16(height); out.write(0)
            out.write(minCodeSize)
            val data = GifScaler.Lzw.encode(pixels, minCodeSize)
            var pos = 0
            while (pos < data.size) {
                val n = minOf(255, data.size - pos)
                out.write(n); out.write(data, pos, n); pos += n
            }
            out.write(0)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    /** Set PLEKTRA_GIF_DUMP to a folder to look at the results with another program. */
    private fun dump(name: String, bytes: ByteArray) {
        val folder = System.getenv("PLEKTRA_GIF_DUMP") ?: return
        File(folder).apply { mkdirs() }.resolve(name).writeBytes(bytes)
    }
}
