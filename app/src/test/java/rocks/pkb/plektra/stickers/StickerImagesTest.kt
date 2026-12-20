package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerImages.Format
import rocks.pkb.plektra.stickers.StickerSending.Choice

class StickerImagesTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `formats are recognised from their first bytes`() {
        assertEquals(Format.PNG, StickerImages.sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertEquals(Format.GIF, StickerImages.sniff("GIF89a".toByteArray()))
        assertEquals(Format.GIF, StickerImages.sniff("GIF87a".toByteArray()))
        assertEquals(Format.JPEG, StickerImages.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals(Format.WEBP, StickerImages.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertEquals(Format.OTHER, StickerImages.sniff("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray()))
        assertEquals(Format.OTHER, StickerImages.sniff("hello".toByteArray()))
        assertEquals(Format.OTHER, StickerImages.sniff(ByteArray(0)))
    }

    @Test
    fun `large pictures shrink to 512 on the longer side`() {
        assertEquals(512 to 384, StickerImages.fitWithin(4000, 3000))
        assertEquals(288 to 512, StickerImages.fitWithin(1080, 1920))
        assertEquals(512 to 512, StickerImages.fitWithin(1000, 1000))
        assertEquals(512 to 1, StickerImages.fitWithin(5000, 2))
    }

    @Test
    fun `small pictures keep their size`() {
        assertEquals(300 to 200, StickerImages.fitWithin(300, 200))
        assertEquals(512 to 100, StickerImages.fitWithin(512, 100))
    }

    @Test
    fun `sizes read like the settings screen shows them`() {
        assertEquals("900 B", StickerImages.formatSize(900))
        assertEquals("312 KB", StickerImages.formatSize(312 * 1024))
        assertEquals("1,5 MB", StickerImages.formatSize(1536L * 1024))
    }

    @Test
    fun `animated stickers go as gif only where the app declares gif`() {
        assertEquals(Choice.GIF, StickerSending.choose(true, arrayOf("image/png", "image/gif")))
        assertEquals(Choice.GIF, StickerSending.choose(true, arrayOf("image/*")))
        assertEquals(Choice.PNG, StickerSending.choose(true, arrayOf("image/png", "image/jpeg")))
        assertEquals(Choice.CLIPBOARD, StickerSending.choose(true, arrayOf("image/gif.custom")))
        assertEquals(Choice.CLIPBOARD, StickerSending.choose(true, null))
    }

    @Test
    fun `still stickers go as png`() {
        assertEquals(Choice.PNG, StickerSending.choose(false, arrayOf("image/gif", "image/png")))
        assertEquals(Choice.CLIPBOARD, StickerSending.choose(false, arrayOf("image/gif")))
        assertEquals(Choice.CLIPBOARD, StickerSending.choose(false, emptyArray()))
    }
}
