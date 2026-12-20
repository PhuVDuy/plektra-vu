package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerProbe.Outcome

class StickerProbeTest {

    @Test
    fun `an exact or wildcard type accepts png`() {
        assertTrue(StickerProbe.accepts(arrayOf("image/png"), "image/png"))
        assertTrue(StickerProbe.accepts(arrayOf("image/gif", "image/*"), "image/png"))
        assertTrue(StickerProbe.accepts(arrayOf("*/*"), "image/png"))
        assertTrue(StickerProbe.accepts(arrayOf("IMAGE/PNG"), "image/png"))
        assertTrue(StickerProbe.accepts(arrayOf(" image/png "), "image/png"))
    }

    @Test
    fun `other types and nothing declared do not accept png`() {
        assertFalse(StickerProbe.accepts(null, "image/png"))
        assertFalse(StickerProbe.accepts(emptyArray(), "image/png"))
        assertFalse(StickerProbe.accepts(arrayOf("image/gif", "image/webp"), "image/png"))
        assertFalse(StickerProbe.accepts(arrayOf("image/webp.wasticker"), "image/png"))
        assertFalse(StickerProbe.accepts(arrayOf("video/*"), "image/png"))
        assertFalse(StickerProbe.accepts(arrayOf("image", "", "png"), "image/png"))
    }

    @Test
    fun `a log line names the app, the declared types and what happened`() {
        assertEquals(
            "Zalo (com.zing.zalo): image/png, image/gif → gửi thẳng · GIF: có",
            StickerProbe.describe("Zalo", "com.zing.zalo", arrayOf("image/png", "image/gif"), Outcome.COMMITTED),
        )
        assertEquals(
            "Telegram (org.telegram.messenger): image/png → app từ chối, đã chép vào clipboard · GIF: không",
            StickerProbe.describe("Telegram", "org.telegram.messenger", arrayOf("image/png"), Outcome.REJECTED),
        )
        assertEquals(
            "Notes (com.example.notes): (không khai báo) → không nhận ảnh, đã chép vào clipboard · GIF: không",
            StickerProbe.describe("Notes", "com.example.notes", emptyArray(), Outcome.NOT_DECLARED),
        )
        assertEquals(
            "? (?): (không khai báo) → không có ô đang gõ, đã chép vào clipboard · GIF: không",
            StickerProbe.describe(null, null, null, Outcome.NO_EDITOR),
        )
    }

    @Test
    fun `animated stickers say whether the gif or its first frame went`() {
        assertEquals(
            "Teams (com.microsoft.teams): image/png, image/gif → gửi thẳng GIF · GIF: có",
            StickerProbe.describe("Teams", "com.microsoft.teams", arrayOf("image/png", "image/gif"), Outcome.COMMITTED_GIF),
        )
        assertEquals(
            "WhatsApp (com.whatsapp): image/png → app không nhận GIF, gửi khung đầu PNG · GIF: không",
            StickerProbe.describe("WhatsApp", "com.whatsapp", arrayOf("image/png"), Outcome.COMMITTED_STILL),
        )
    }

    @Test
    fun `the label is left out when it is the package name`() {
        assertEquals(
            "com.example.app: image/* → gửi thẳng · GIF: có",
            StickerProbe.describe("com.example.app", "com.example.app", arrayOf("image/*"), Outcome.COMMITTED),
        )
    }

    @Test
    fun `the log keeps only the newest lines`() {
        val lines = (1..5).map { "line $it" }
        assertEquals(listOf("line 4", "line 5", "new"), StickerProbe.appendTrimmed(lines, "new", max = 3))
        assertEquals(listOf("new"), StickerProbe.appendTrimmed(emptyList(), "new", max = 3))
    }
}
