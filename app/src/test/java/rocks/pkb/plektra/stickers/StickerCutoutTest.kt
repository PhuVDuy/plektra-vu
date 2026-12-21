package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerCutout.Bounds

class StickerCutoutTest {

    private val clear = 0x00000000
    private val red = 0xFFFF0000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private fun alpha(color: Int) = color ushr 24
    private fun red(color: Int) = (color shr 16) and 0xFF
    private fun green(color: Int) = (color shr 8) and 0xFF

    private fun canvas(width: Int, height: Int, fill: (Int, Int) -> Int) =
        IntArray(width * height) { fill(it % width, it / width) }

    @Test
    fun `an empty picture has no subject`() {
        assertNull(StickerCutout.subjectBounds(IntArray(100) { clear }, 10, 10))
    }

    @Test
    fun `the subject is cropped to its visible pixels`() {
        val pixels = canvas(10, 10) { x, y -> if (x in 4..6 && y in 5..6) red else clear }
        assertEquals(Bounds(4, 5, 7, 7), StickerCutout.subjectBounds(pixels, 10, 10))
    }

    @Test
    fun `faint leftovers of the background do not widen the crop`() {
        val pixels = canvas(10, 10) { x, y ->
            when {
                x in 4..6 && y in 5..6 -> red
                x == 0 && y == 0 -> 0x08FF0000 // almost transparent speck
                else -> clear
            }
        }
        assertEquals(Bounds(4, 5, 7, 7), StickerCutout.subjectBounds(pixels, 10, 10))
    }

    @Test
    fun `a large subject is shrunk so the sticker with its border fits 512 px`() {
        val fit = StickerCutout.fit(1000, 500, padding = 12)
        assertEquals(488, fit.subjectWidth)
        assertEquals(244, fit.subjectHeight)
        assertEquals(512, fit.width)
        assertEquals(268, fit.height)
    }

    @Test
    fun `a small subject keeps its size`() {
        val fit = StickerCutout.fit(300, 200, padding = 12)
        assertEquals(300, fit.subjectWidth)
        assertEquals(324, fit.width)
        assertEquals(224, fit.height)
        val tall = StickerCutout.fit(40, 3000, padding = 0)
        assertEquals(512, tall.height)
        assertTrue(tall.subjectWidth >= 1)
    }

    @Test
    fun `the white border surrounds the subject at the chosen width`() {
        val size = 21
        val pixels = canvas(size, size) { x, y -> if (x == 10 && y == 10) red else clear }
        val out = StickerCutout.outline(pixels, size, size, radius = 3f)
        // The subject itself is unchanged.
        assertEquals(red, out[10 * size + 10])
        // Within the radius: white, opaque.
        val near = out[10 * size + 12]
        assertEquals(255, alpha(near))
        assertEquals(255, green(near))
        // At the edge: partly covered, still white.
        val edge = out[10 * size + 13]
        assertTrue(alpha(edge) in 1..254)
        assertEquals(255, red(edge))
        // Beyond it: untouched.
        assertEquals(clear, out[10 * size + 15])
        assertEquals(clear, out[0])
    }

    @Test
    fun `soft edges of the subject blend onto the border instead of showing the background`() {
        val pixels = canvas(9, 9) { x, y ->
            when {
                x == 4 && y == 4 -> red
                x == 5 && y == 4 -> 0x80FF0000.toInt() // half transparent red
                else -> clear
            }
        }
        val blended = StickerCutout.outline(pixels, 9, 9, radius = 2f)[4 * 9 + 5]
        assertEquals(255, alpha(blended))
        assertEquals(255, red(blended))
        assertTrue(green(blended) in 120..135) // half red over white
    }

    @Test
    fun `no border leaves the picture as it was`() {
        val pixels = canvas(9, 9) { x, y -> if (x == 4 && y == 4) red else clear }
        assertEquals(pixels.toList(), StickerCutout.outline(pixels, 9, 9, radius = 0f).toList())
        assertEquals(white, StickerCutout.outline(pixels, 9, 9, radius = 2f)[4 * 9 + 5])
    }
}
