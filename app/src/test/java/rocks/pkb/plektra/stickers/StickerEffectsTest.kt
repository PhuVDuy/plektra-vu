package rocks.pkb.plektra.stickers

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerEdits.Frame
import rocks.pkb.plektra.stickers.StickerEdits.Shape

class StickerEffectsTest {

    private val red = 0xFFFF0000.toInt()
    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    private fun alpha(c: Int) = c ushr 24
    private fun channels(c: Int) = Triple((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    @Test
    fun `the background mask makes the background transparent and keeps the subject`() {
        val pixels = intArrayOf(red, red, argb(200, 0, 0, 255))
        val masked = StickerEffects.applyMask(pixels, intArrayOf(0, 255, 128))
        assertEquals(0, alpha(masked[0]))
        assertEquals(red, masked[1])
        assertEquals(100, alpha(masked[2])) // 200 × 128 / 255
        assertEquals(Triple(0, 0, 255), channels(masked[2]))
    }

    @Test
    fun `black and white keeps transparency`() {
        val out = StickerEffects.adjustColors(intArrayOf(red, argb(90, 0, 255, 0)), hue = 0, grayscale = true)
        assertEquals(Triple(76, 76, 76), channels(out[0]))
        assertEquals(255, alpha(out[0]))
        assertEquals(Triple(150, 150, 150), channels(out[1]))
        assertEquals(90, alpha(out[1]))
    }

    @Test
    fun `the hue slider turns the colour wheel`() {
        assertEquals(red, StickerEffects.adjustColors(intArrayOf(red), hue = 0, grayscale = false)[0])
        assertEquals(Triple(0, 255, 0), channels(StickerEffects.adjustColors(intArrayOf(red), hue = 120, grayscale = false)[0]))
        assertEquals(Triple(0, 0, 255), channels(StickerEffects.adjustColors(intArrayOf(red), hue = -120, grayscale = false)[0]))
        // Greys have no hue and stay as they are.
        val grey = argb(255, 128, 128, 128)
        assertEquals(grey, StickerEffects.adjustColors(intArrayOf(grey), hue = 77, grayscale = false)[0])
    }

    @Test
    fun `without a frame the subject is scaled to 512 px`() {
        val layout = StickerEffects.layout(1000, 500, StickerEdits())
        assertEquals(512, layout.subjectWidth)
        assertEquals(256, layout.subjectHeight)
        assertEquals(512, layout.width)
        assertEquals(256, layout.height)
        assertEquals(0, layout.subjectX)
    }

    @Test
    fun `a border gets room around the subject`() {
        val layout = StickerEffects.layout(1000, 500, StickerEdits(frame = Frame.OUTLINE, outlineWidth = 9))
        assertEquals(11, layout.subjectX)
        assertEquals(490, layout.subjectWidth)
        assertEquals(512, layout.width)
        assertTrue(layout.height <= 512)
    }

    @Test
    fun `a rounded square background is square and holds the subject with its padding`() {
        val edits = StickerEdits(frame = Frame.OUTLINE_AND_BACKGROUND, outlineWidth = 9, backgroundPadding = 16)
        val layout = StickerEffects.layout(1000, 500, edits)
        assertEquals(layout.width, layout.height)
        assertTrue(layout.width <= 512)
        val inset = 9 + 2 + 16
        assertTrue(layout.subjectX >= inset)
        assertTrue(layout.subjectX + layout.subjectWidth <= layout.width - inset)
        assertTrue(layout.subjectY >= inset)
        assertTrue(layout.subjectY + layout.subjectHeight <= layout.height - inset)
    }

    @Test
    fun `a round background holds the whole subject inside the circle`() {
        for ((w, h) in listOf(1000 to 500, 300 to 300, 40 to 900)) {
            val edits = StickerEdits(frame = Frame.BACKGROUND, backgroundShape = Shape.CIRCLE, backgroundPadding = 10)
            val layout = StickerEffects.layout(w, h, edits)
            assertEquals(layout.width, layout.height)
            assertTrue(layout.width <= 512)
            val radius = layout.width / 2.0
            val cx = layout.subjectX + layout.subjectWidth / 2.0 - radius
            val cy = layout.subjectY + layout.subjectHeight / 2.0 - radius
            val farthest = hypot(kotlin.math.abs(cx) + layout.subjectWidth / 2.0, kotlin.math.abs(cy) + layout.subjectHeight / 2.0)
            assertTrue("$w×$h: corner at $farthest, radius $radius", farthest <= radius - 10 + 1.0)
        }
    }

    @Test
    fun `small subjects are not enlarged`() {
        val layout = StickerEffects.layout(120, 80, StickerEdits(frame = Frame.OUTLINE, outlineWidth = 4))
        assertEquals(120, layout.subjectWidth)
        assertEquals(80, layout.subjectHeight)
    }

    @Test
    fun `background shapes are filled with smooth edges`() {
        val square = StickerEffects.background(100, 100, Shape.ROUNDED, red)
        assertEquals(red, square[50 * 100 + 50])
        assertEquals(red, square[50]) // middle of the top edge
        assertEquals(0, alpha(square[0])) // rounded corner
        val circle = StickerEffects.background(100, 100, Shape.CIRCLE, red)
        assertEquals(red, circle[50 * 100 + 50])
        assertEquals(0, alpha(circle[0]))
        assertEquals(0, alpha(circle[10 * 100 + 10]))
        assertTrue(alpha(circle[50 * 100 + 0]) in 1..255) // touches the left edge, softly
    }

    @Test
    fun `when editing several stickers only the changed settings are applied`() {
        val own = StickerEdits(frame = Frame.BACKGROUND, backgroundColor = red, hue = 30)
        val panel = StickerEdits(grayscale = true, frame = Frame.OUTLINE, hue = 90)
        val merged = own.withFields(panel, setOf(StickerEdits.Field.GRAYSCALE))
        assertEquals(true, merged.grayscale)
        assertEquals(Frame.BACKGROUND, merged.frame)
        assertEquals(30, merged.hue)
        assertEquals(red, merged.backgroundColor)
        assertEquals(panel, own.withFields(panel, StickerEdits.Field.entries.toSet()))
    }
}
