package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerCardModel.Focus

class StickerCardModelTest {

    private fun sticker(id: String, set: String = StickerCatalog.UNSORTED_SET_ID, vararg tags: String) =
        Sticker(id = id, setId = set, file = "$id.png", width = 1, height = 1, tags = tags.toList())

    private val catalog = StickerCatalog(
        sets = StickerCatalog().sets + StickerSet("cats", "Mèo nhà") + StickerSet("work", "Công việc"),
        stickers = listOf(
            sticker("a", "work", "vui", "chào"),
            sticker("b", "cats", "mèo con", "buồn"),
            sticker("c", StickerCatalog.UNSORTED_SET_ID, "mèo"),
            sticker("d", StickerCatalog.UNSORTED_SET_ID, "mẹo hay"),
        ),
    )

    @Test
    fun `plain text drops marks and case`() {
        assertEquals("meo den", StickerCardModel.plain("  Mèo   Đen "))
        assertEquals("nguoi", StickerCardModel.plain("người"))
    }

    @Test
    fun `a search without marks finds tags with marks`() {
        assertEquals(listOf("c", "b", "d"), StickerCardModel.search(catalog, "meo").map { it.id })
        assertEquals(listOf("a"), StickerCardModel.search(catalog, "CHAO").map { it.id })
    }

    @Test
    fun `typed with marks the marks must match`() {
        assertEquals(listOf("c", "b"), StickerCardModel.search(catalog, "mèo").map { it.id })
        assertEquals(listOf("d"), StickerCardModel.search(catalog, "mẹo").map { it.id })
    }

    @Test
    fun `set names count and every word must be found`() {
        assertEquals(listOf("a"), StickerCardModel.search(catalog, "cong viec").map { it.id })
        assertEquals(listOf("b"), StickerCardModel.search(catalog, "nha buon").map { it.id })
        assertEquals(emptyList<String>(), StickerCardModel.search(catalog, "   ").map { it.id })
    }

    @Test
    fun `suggested tags come from recent then most used, not those on the sticker`() {
        val withRecent = catalog.copy(recentTags = listOf("buồn", "chào"),
            stickers = catalog.stickers + sticker("e", StickerCatalog.UNSORTED_SET_ID, "vui"))
        val target = withRecent.sticker("c")!!
        assertEquals(listOf("buồn", "chào", "vui", "mèo con", "mẹo hay"), StickerCardModel.suggestedTags(withRecent, target))
    }

    @Test
    fun `arrows move in the row and between rows`() {
        val rows = listOf(6, 3, 5)
        assertEquals(Focus(0, 1), StickerCardModel.move(Focus(0, 0), KeyEvent.KEYCODE_DPAD_RIGHT, rows))
        assertEquals(Focus(0, 0), StickerCardModel.move(Focus(0, 0), KeyEvent.KEYCODE_DPAD_LEFT, rows))
        assertEquals(Focus(0, 5), StickerCardModel.move(Focus(0, 5), KeyEvent.KEYCODE_DPAD_RIGHT, rows))
        assertEquals(Focus(1, 2), StickerCardModel.move(Focus(0, 5), KeyEvent.KEYCODE_DPAD_DOWN, rows))
        assertEquals(Focus(2, 2), StickerCardModel.move(Focus(1, 2), KeyEvent.KEYCODE_DPAD_DOWN, rows))
        assertEquals(Focus(2, 2), StickerCardModel.move(Focus(2, 2), KeyEvent.KEYCODE_DPAD_DOWN, rows))
        assertEquals(Focus(1, 2), StickerCardModel.move(Focus(2, 4), KeyEvent.KEYCODE_DPAD_UP, rows))
        // A pane that closed: the mark comes back within the rows left.
        assertEquals(Focus(0, 3), StickerCardModel.move(Focus(2, 3), KeyEvent.KEYCODE_UNKNOWN, listOf(6)))
    }
}
