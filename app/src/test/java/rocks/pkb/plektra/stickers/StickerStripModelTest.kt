package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerCatalog.Companion.UNSORTED_SET_ID
import rocks.pkb.plektra.stickers.StickerStripModel.KeyAction
import rocks.pkb.plektra.stickers.StickerStripModel.Tab

class StickerStripModelTest {

    private fun sticker(id: String, setId: String = UNSORTED_SET_ID) =
        Sticker(id = id, setId = setId, file = "$id.png", width = 512, height = 512)

    private val catalog = StickerCatalog()
        .createSet("cats", "Mèo")
        .createSet("empty", "Trống")
        .createSet("work", "Việc")
        .addSticker(sticker("a", "cats"))
        .addSticker(sticker("b", "work"))
        .addSticker(sticker("c", "cats"))
        .addSticker(sticker("d"))
        .pin("c").pin("a")
        .markSent("b")

    @Test
    fun `tabs are favourites, recent, then the sets that have stickers in their order`() {
        assertEquals(
            listOf(Tab.Favorites, Tab.Recent, Tab.Set(UNSORTED_SET_ID), Tab.Set("cats"), Tab.Set("work")),
            StickerStripModel.tabs(catalog)
        )
    }

    @Test
    fun `each tab lists its stickers in the user's order`() {
        assertEquals(listOf("c", "a"), StickerStripModel.stickers(catalog, Tab.Favorites).map { it.id })
        assertEquals(listOf("b"), StickerStripModel.stickers(catalog, Tab.Recent).map { it.id })
        assertEquals(listOf("a", "c"), StickerStripModel.stickers(catalog, Tab.Set("cats")).map { it.id })
        assertEquals(emptyList<String>(), StickerStripModel.stickers(catalog, Tab.Set("gone")).map { it.id })
    }

    @Test
    fun `the strip opens on favourites, or the first tab with stickers when there are none`() {
        assertEquals(Tab.Favorites, StickerStripModel.initialTab(catalog))
        val noFavorites = catalog.unpin("a").unpin("c")
        assertEquals(Tab.Recent, StickerStripModel.initialTab(noFavorites))
        val nothingSent = StickerCatalog().createSet("cats", "Mèo").addSticker(sticker("a", "cats"))
        assertEquals(Tab.Set("cats"), StickerStripModel.initialTab(nothingSent))
        assertEquals(Tab.Favorites, StickerStripModel.initialTab(StickerCatalog()))
    }

    @Test
    fun `tab keys step through the tabs and wrap around`() {
        val tabs = StickerStripModel.tabs(catalog)
        assertEquals(Tab.Recent, StickerStripModel.neighbour(tabs, Tab.Favorites, +1))
        assertEquals(Tab.Set("work"), StickerStripModel.neighbour(tabs, Tab.Favorites, -1))
        assertEquals(Tab.Favorites, StickerStripModel.neighbour(tabs, Tab.Set("work"), +1))
        // A tab that disappeared (its set was emptied) falls back to the first one.
        assertEquals(Tab.Favorites, StickerStripModel.neighbour(tabs, Tab.Set("gone"), +1))
    }

    @Test
    fun `the top letter row picks the visible stickers by position while picking`() {
        val row = listOf(
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_T,
            KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P
        )
        row.forEachIndexed { index, key -> assertEquals(KeyAction.Send(index), StickerStripModel.keyAction(key, false)) }
        assertEquals("QWERTYUIOP", (0 until 10).joinToString("") { StickerStripModel.slotLabel(it)!! })
        assertNull(StickerStripModel.slotLabel(10))
    }

    @Test
    fun `while picking, other keys switch tabs, scroll, leave or leave and type`() {
        assertEquals(KeyAction.PreviousTab, StickerStripModel.keyAction(KeyEvent.KEYCODE_COMMA, false))
        assertEquals(KeyAction.NextTab, StickerStripModel.keyAction(KeyEvent.KEYCODE_PERIOD, false))
        assertEquals(KeyAction.ScrollBack, StickerStripModel.keyAction(KeyEvent.KEYCODE_DPAD_LEFT, false))
        assertEquals(KeyAction.ScrollForward, StickerStripModel.keyAction(KeyEvent.KEYCODE_DPAD_RIGHT, false))
        // Back, Esc and Enter leave picking; the strip stays open.
        assertEquals(KeyAction.Leave, StickerStripModel.keyAction(KeyEvent.KEYCODE_BACK, false))
        assertEquals(KeyAction.Leave, StickerStripModel.keyAction(KeyEvent.KEYCODE_ESCAPE, false))
        assertEquals(KeyAction.Leave, StickerStripModel.keyAction(KeyEvent.KEYCODE_ENTER, false))
        // A letter outside the sticker row leaves picking and types.
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_A, false))
        assertEquals(KeyAction.Search, StickerStripModel.keyAction(KeyEvent.KEYCODE_SPACE, false))
        assertEquals(KeyAction.OpenCard(0), StickerStripModel.keyAction(KeyEvent.KEYCODE_Q, false, shift = true))
        assertEquals(KeyAction.OpenCard(9), StickerStripModel.keyAction(KeyEvent.KEYCODE_P, false, shift = true))
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_Q, true, shift = true))
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_DEL, false))
        // Modifiers and chords stay with the keyboard, so the same shortcut can leave again.
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_SHIFT_LEFT, false))
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_ALT_LEFT, false))
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_SYM, false))
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_Q, true))
        assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(KeyEvent.KEYCODE_COMMA, true))
    }

    @Test
    fun `an open strip that is not picking leaves every key to typing`() {
        listOf(KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_A)
            .forEach { assertEquals(KeyAction.Ignore, StickerStripModel.keyAction(it, false, picking = false)) }
    }
}
