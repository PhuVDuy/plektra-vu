package rocks.pkb.plektra.stickers

import android.view.KeyEvent

/**
 * What the sticker strip on the keyboard shows and how keys act on it, apart from any view.
 *
 * Tabs: Favourites, Recent, then each set that has stickers. An open strip leaves the keys to
 * typing. While picking with keys (item 5), the top letter row (Q…P) sends the sticker in that
 * position among the ones fully on screen and stays picking; Shift + the letter opens its card (E1);
 * Space opens the search (E2); `,` and `.` switch tabs; ← → scroll;
 * Back, Esc and Enter stop picking. Any other key stops picking and types as usual, and chords
 * with Alt, Ctrl, Sym or Meta are left to the keyboard so the same shortcut can stop it again.
 */
internal object StickerStripModel {

    sealed class Tab {
        data object Favorites : Tab()
        data object Recent : Tab()
        data class Set(val id: String) : Tab()
    }

    sealed class KeyAction {
        data class Send(val slot: Int) : KeyAction()
        /** E1: Shift + the letter opens the card of that sticker. */
        data class OpenCard(val slot: Int) : KeyAction()
        /** E2: Space opens the search. */
        data object Search : KeyAction()
        /** E3: Shift + Space shows 1, 2 or 3 rows of stickers. */
        data object CycleRows : KeyAction()
        data object PreviousTab : KeyAction()
        data object NextTab : KeyAction()
        data object ScrollBack : KeyAction()
        data object ScrollForward : KeyAction()
        /** Stop picking with keys; the strip stays open. */
        data object Leave : KeyAction()
        /** Stop picking and let the key type as usual. */
        data object LeaveAndType : KeyAction()
        /** Leave the key to the keyboard; the strip stays open. */
        data object Ignore : KeyAction()
    }

    private val SLOT_KEYS = listOf(
        KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_T,
        KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
    )
    private const val SLOT_LABELS = "QWERTYUIOP"

    /** E3: the letter rows of the keyboard, one per strip row. A slot is row × [ROW_WIDTH] + column. */
    private val ROW_KEYS = listOf(
        SLOT_KEYS,
        listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G,
            KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L),
        listOf(KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_B,
            KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_M),
    )
    private val ROW_LABELS = listOf(SLOT_LABELS, "ASDFGHJKL", "ZXCVBNM")
    const val ROW_WIDTH = 10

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

    fun isModifier(keyCode: Int): Boolean = keyCode in MODIFIER_KEYS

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

    /** E3: the key label of the sticker in [row] and [column] among the columns fully on screen. */
    fun slotLabel(row: Int, column: Int): String? = ROW_LABELS.getOrNull(row)?.getOrNull(column)?.toString()

    /**
     * E3: the position in the list of [slot] in a strip of [rows] rows whose first column fully on
     * screen is [firstColumn]. Stickers fill each column top to bottom, then the next column.
     */
    fun positionOf(slot: Int, rows: Int, firstColumn: Int): Int =
        (firstColumn + slot % ROW_WIDTH) * rows + slot / ROW_WIDTH

    fun keyAction(
        keyCode: Int,
        chordModifierActive: Boolean,
        picking: Boolean = true,
        shift: Boolean = false,
        rows: Int = 1,
    ): KeyAction {
        if (!picking || keyCode in MODIFIER_KEYS || chordModifierActive) return KeyAction.Ignore
        ROW_KEYS.take(rows.coerceIn(1, ROW_KEYS.size)).forEachIndexed { row, keys ->
            val column = keys.indexOf(keyCode)
            if (column >= 0) {
                val slot = row * ROW_WIDTH + column
                return if (shift) KeyAction.OpenCard(slot) else KeyAction.Send(slot)
            }
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_SPACE -> if (shift) KeyAction.CycleRows else KeyAction.Search
            KeyEvent.KEYCODE_COMMA -> KeyAction.PreviousTab
            KeyEvent.KEYCODE_PERIOD -> KeyAction.NextTab
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyAction.ScrollBack
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyAction.ScrollForward
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyAction.Leave
            else -> KeyAction.LeaveAndType
        }
    }
}
