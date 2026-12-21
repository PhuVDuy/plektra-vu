package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessengerPrepTest {

    @Test
    fun `the most colours that stay within 9_5 KB are chosen, down to the floor of 16`() {
        val sizes = mapOf(24 to 10_400, 22 to 9_900, 20 to 9_700, 18 to 9_000, 16 to 8_000)
        assertEquals(20, MessengerPrep.mostColoursWithin(MessengerPrep.COLOUR_STEPS) { sizes.getValue(it) })
        assertEquals(24, MessengerPrep.mostColoursWithin(MessengerPrep.COLOUR_STEPS) { 9_400 })
        // Under the floor: nothing, so the sticker goes in a frame.
        assertNull(MessengerPrep.mostColoursWithin(MessengerPrep.COLOUR_STEPS) { 9_800 })
        assertEquals(24, MessengerPrep.COLOUR_STEPS.first())
        assertEquals(16, MessengerPrep.COLOUR_STEPS.last())
        assertEquals(9_728, MessengerPrep.LIMIT_BYTES)
    }

    @Test
    fun `colours are only encoded until one fits`() {
        val tried = mutableListOf<Int>()
        MessengerPrep.mostColoursWithin(MessengerPrep.COLOUR_STEPS) { tried += it; if (it <= 20) 9_000 else 12_000 }
        assertEquals(listOf(24, 22, 20), tried)
    }

    @Test
    fun `the size slider snaps to steps of 5 between 40 and 100 percent`() {
        assertEquals(55, MessengerPrep.DEFAULT_SCALE)
        assertEquals(55, MessengerPrep.scaleOf(56))
        assertEquals(60, MessengerPrep.scaleOf(58))
        assertEquals(40, MessengerPrep.scaleOf(10))
        assertEquals(100, MessengerPrep.scaleOf(130))
    }

    @Test
    fun `messenger settings default sensibly and survive saving`() {
        val fresh = StickerCatalog()
        assertTrue(fresh.isLimited(StickerCatalog.MESSENGER_PACKAGE))
        assertFalse(fresh.isLimited("com.zing.zalo"))
        assertFalse(fresh.isLimited(null))
        assertEquals(55, fresh.messengerScale)
        assertEquals(StickerFrames.Style.AIRMAIL, fresh.frameSpec.style)
        assertEquals(StickerFrames.AIRMAIL_RED, fresh.frameSpec.lineColor)
        assertEquals(StickerFrames.AIRMAIL_BLUE, fresh.frameSpec.line2Color)

        val old = """{"sets":[{"id":"unsorted","name":""}],"stickers":[{"id":"a","setId":"unsorted","file":"a.png","width":1,"height":1}]}"""
        val loaded = StickerCatalog.fromJson(old)
        assertTrue(loaded.isLimited(StickerCatalog.MESSENGER_PACKAGE))
        assertEquals(MessengerPrep.Mode.AUTO, MessengerPrep.Mode.fromId(loaded.sticker("a")!!.messengerMode))

        val changed = loaded.withMessengerScale(72).withLimited("com.zing.zalo", true)
            .withLimited(StickerCatalog.MESSENGER_PACKAGE, false)
            .copy(frameLine = 0xFF00FF00.toInt())
            .setMessengerMode("a", MessengerPrep.Mode.FRAME)
        val again = StickerCatalog.fromJson(changed.toJson())
        assertEquals(70, again.messengerScale)
        assertEquals(listOf("com.zing.zalo"), again.limitedApps)
        assertEquals(0xFF00FF00.toInt(), again.frameSpec.lineColor)
        assertEquals("frame", again.sticker("a")!!.messengerMode)
    }

    @Test
    fun `a new frame style starts with its own colours`() {
        val custom = StickerCatalog().copy(frameBackground = 1, frameLine = 2, frameLine2 = 3)
        val lace = custom.withFrameStyle(StickerFrames.Style.LACE)
        assertEquals(StickerFrames.Style.LACE, lace.frameSpec.style)
        assertEquals(StickerFrames.IVORY, lace.frameSpec.backgroundColor)
        assertEquals(StickerFrames.LACE_BROWN, lace.frameSpec.lineColor)
        assertEquals(custom, custom.withFrameStyle(StickerFrames.Style.AIRMAIL))
        assertEquals(StickerFrames.Style.AIRMAIL, StickerFrames.Style.fromId("no such"))
    }

    @Test
    fun `automatic sends transparent above the floor and framed below it`() {
        assertEquals(
            MessengerPrep.Decision.Transparent(22, "≤ 24 màu và ≤ 9,5 KB"),
            MessengerPrep.decide(MessengerPrep.Mode.AUTO) { if (it <= 22) 9_000 else 10_000 },
        )
        val framed = MessengerPrep.decide(MessengerPrep.Mode.AUTO) { 12_000 + it }
        assertTrue(framed.toString(), framed is MessengerPrep.Decision.Framed)
    }

    @Test
    fun `chosen by hand, a sticker is framed or forced transparent`() {
        assertTrue(MessengerPrep.decide(MessengerPrep.Mode.FRAME) { 100 } is MessengerPrep.Decision.Framed)
        assertEquals(
            12,
            (MessengerPrep.decide(MessengerPrep.Mode.TRANSPARENT) { if (it <= 12) 9_000 else 20_000 }
                as MessengerPrep.Decision.Transparent).colours,
        )
        assertEquals(MessengerPrep.Decision.Smaller, MessengerPrep.decide(MessengerPrep.Mode.TRANSPARENT) { 50_000 })
    }

    /** Real encoder sizes: a flat drawing fits easily, noise never does. */
    @Test
    fun `real palette pngs of a flat drawing fit and of noise do not`() {
        val side = MessengerPrep.SIDE
        val flat = IntArray(side * side) { i ->
            val x = i % side
            val y = i / side
            when {
                x !in 58..197 || y !in 58..197 -> 0
                x < 128 -> 0xFFE53935.toInt()
                else -> 0xFF1E88E5.toInt()
            }
        }
        val drawing = MessengerPrep.decide(MessengerPrep.Mode.AUTO) { PalettePng.encode(flat, side, side, it).size }
        assertEquals(24, (drawing as MessengerPrep.Decision.Transparent).colours)

        val random = java.util.Random(7)
        val noise = IntArray(side * side) { (0xFF shl 24) or random.nextInt(0xFFFFFF) }
        val photo = MessengerPrep.decide(MessengerPrep.Mode.AUTO) { PalettePng.encode(noise, side, side, it).size }
        assertTrue(photo is MessengerPrep.Decision.Framed)
    }
}

