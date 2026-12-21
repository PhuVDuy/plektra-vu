package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerSender.Outcome

class StickerSenderTest {

    @Test
    fun `an exact or wildcard type accepts png`() {
        assertTrue(StickerSender.accepts(arrayOf("image/png"), "image/png"))
        assertTrue(StickerSender.accepts(arrayOf("image/gif", "image/*"), "image/png"))
        assertTrue(StickerSender.accepts(arrayOf("*/*"), "image/png"))
        assertTrue(StickerSender.accepts(arrayOf("IMAGE/PNG"), "image/png"))
        assertTrue(StickerSender.accepts(arrayOf(" image/png "), "image/png"))
    }

    @Test
    fun `other types and nothing declared do not accept png`() {
        assertFalse(StickerSender.accepts(null, "image/png"))
        assertFalse(StickerSender.accepts(emptyArray(), "image/png"))
        assertFalse(StickerSender.accepts(arrayOf("image/gif", "image/webp"), "image/png"))
        assertFalse(StickerSender.accepts(arrayOf("image/webp.wasticker"), "image/png"))
        assertFalse(StickerSender.accepts(arrayOf("video/*"), "image/png"))
        assertFalse(StickerSender.accepts(arrayOf("image", "", "png"), "image/png"))
    }

    @Test
    fun `a log line names the app, the declared types and what happened`() {
        assertEquals(
            "Zalo (com.zing.zalo): image/png, image/gif → gửi thẳng · GIF: có",
            StickerSender.describe("Zalo", "com.zing.zalo", arrayOf("image/png", "image/gif"), Outcome.COMMITTED),
        )
        assertEquals(
            "Telegram (org.telegram.messenger): image/png → app từ chối, đã chép vào clipboard · GIF: không",
            StickerSender.describe("Telegram", "org.telegram.messenger", arrayOf("image/png"), Outcome.REJECTED),
        )
        assertEquals(
            "Notes (com.example.notes): (không khai báo) → không nhận ảnh, đã chép vào clipboard · GIF: không",
            StickerSender.describe("Notes", "com.example.notes", emptyArray(), Outcome.NOT_DECLARED),
        )
        assertEquals(
            "? (?): (không khai báo) → không có ô đang gõ, đã chép vào clipboard · GIF: không",
            StickerSender.describe(null, null, null, Outcome.NO_EDITOR),
        )
    }

    @Test
    fun `animated stickers say whether the gif or its first frame went`() {
        assertEquals(
            "Teams (com.microsoft.teams): image/png, image/gif → gửi thẳng GIF · GIF: có",
            StickerSender.describe("Teams", "com.microsoft.teams", arrayOf("image/png", "image/gif"), Outcome.COMMITTED_GIF),
        )
        assertEquals(
            "WhatsApp (com.whatsapp): image/png → app không nhận GIF, gửi khung đầu PNG · GIF: không",
            StickerSender.describe("WhatsApp", "com.whatsapp", arrayOf("image/png"), Outcome.COMMITTED_STILL),
        )
    }

    @Test
    fun `the label is left out when it is the package name`() {
        assertEquals(
            "com.example.app: image/* → gửi thẳng · GIF: có",
            StickerSender.describe("com.example.app", "com.example.app", arrayOf("image/*"), Outcome.COMMITTED),
        )
    }

    @Test
    fun `the log keeps only the newest lines`() {
        val lines = (1..5).map { "line $it" }
        assertEquals(listOf("line 4", "line 5", "new"), StickerSender.appendTrimmed(lines, "new", max = 3))
        assertEquals(listOf("new"), StickerSender.appendTrimmed(emptyList(), "new", max = 3))
    }
}
