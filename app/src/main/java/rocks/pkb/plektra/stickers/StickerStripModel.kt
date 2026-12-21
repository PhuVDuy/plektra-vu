package rocks.pkb.plektra.stickers

import android.view.KeyEvent

/**
 * What the sticker strip on the keyboard shows and how keys act on it, apart from any view.
 *
 * Tabs: Favourites, Recent, then each set that has stickers. While the strip is open, the top
 * letter row (Q…P) sends the sticker in that position among the ones fully on screen; `,` and
 * `.` switch tabs; Back closes. Any other key closes the strip and types as usual, and chords
 * with Alt, Ctrl, Sym or Meta are left to the keyboard so a shortcut can close the strip again.
 */
internal object StickerStripModel {

    sealed class Tab {
        data object Favorites : Tab()
        data object Recent : Tab()
        data class Set(val id: String) : Tab()
    }

    sealed class KeyAction {
        data class Send(val slot: Int) : KeyAction()
        data object PreviousTab : KeyAction()
        data object NextTab : KeyAction()
        data object ScrollBack : KeyAction()
        data object ScrollForward : KeyAction()
        data object Close : KeyAction()
        /** Close the strip and let the key type as usual. */
        data object CloseAndType : KeyAction()
        /** Leave the key to the keyboard; the strip stays open. */
        data object Ignore : KeyAction()
    }

    private val SLOT_KEYS = listOf(
        KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_T,
        KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
    )
    private const val SLOT_LABELS = "QWERTYUIOP"

    private val MODIFIER_KEYS = setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
        KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_FUNCTION,
        KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_NUM_LOCK, KeyEvent.KEYCODE_SCROLL_LOCK,
        KeyEvent.KEYCODE_UNKNOWN,
    )

    val SLOT_COUNT: Int get() = SLOT_KEYS.size

    fun tabs(catalog: StickerCatalog): List<Tab> =
        listOf(Tab.Favorites, Tab.Recent) +
            catalog.sets.filter { set -> catalog.stickers.any { it.setId == set.id } }.map { Tab.Set(it.id) }

    fun stickers(catalog: StickerCatalog, tab: Tab): List<Sticker> = when (tab) {
        Tab.Favorites -> catalog.favoriteStickers()
        Tab.Recent -> catalog.recentStickers()
        is Tab.Set -> catalog.stickersIn(tab.id)
    }

    /** Favourites, or the first tab that has stickers while there are none. */
    fun initialTab(catalog: StickerCatalog): Tab =
        tabs(catalog).firstOrNull { stickers(catalog, it).isNotEmpty() } ?: Tab.Favorites

    /** The tab [step] places after [current], wrapping around; the first tab if [current] is gone. */
    fun neighbour(tabs: List<Tab>, current: Tab, step: Int): Tab {
        if (tabs.isEmpty()) return current
        val index = tabs.indexOf(current)
        if (index < 0) return tabs.first()
        return tabs[Math.floorMod(index + step, tabs.size)]
    }

    /** The key label of the [slot]-th sticker fully on screen, or null past the letter row. */
    fun slotLabel(slot: Int): String? = SLOT_LABELS.getOrNull(slot)?.toString()

    fun keyAction(keyCode: Int, chordModifierActive: Boolean): KeyAction {
        if (keyCode in MODIFIER_KEYS || chordModifierActive) return KeyAction.Ignore
        val slot = SLOT_KEYS.indexOf(keyCode)
        if (slot >= 0) return KeyAction.Send(slot)
        return when (keyCode) {
            KeyEvent.KEYCODE_COMMA -> KeyAction.PreviousTab
            KeyEvent.KEYCODE_PERIOD -> KeyAction.NextTab
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyAction.ScrollBack
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyAction.ScrollForward
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> KeyAction.Close
            else -> KeyAction.CloseAndType
        }
    }
}
