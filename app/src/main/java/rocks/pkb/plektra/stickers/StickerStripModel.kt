package rocks.pkb.plektra.stickers

import android.view.KeyEvent

/**
 * What the sticker strip on the keyboard shows and how keys act on it, apart from any view.
 *
 * Tabs: Favourites, Recent, then each set that has stickers. The strip shows a page at a time: 1 to
 * 3 rows shaped like the letter rows of the keyboard (10, 9 and 7 stickers, staggered and centred), in
 * order along each row (E3, builds 3 and 4), so every sticker shown has its key. An open strip leaves the keys
 * to typing. While picking with keys (item 5), the letter rows (Q…P, A…L, Z…M) send the sticker in
 * that place of the page and stay picking; Shift + the letter opens its card (E1); Space opens the
 * search (E2), Shift + Space changes the rows; `,` and `.` switch tabs; ← → turn the page;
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

    /**
     * E3: the letter rows of the keyboard, one per strip row. Slots count along the rows of a page:
     * Q…P are 0–9, A…L 10–18, Z…M 19–25.
     */
    private val ROW_KEYS = listOf(
        SLOT_KEYS,
        listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G,
            KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L),
        listOf(KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_B,
            KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_M),
    )
    private val ROW_LABELS = listOf(SLOT_LABELS, "ASDFGHJKL", "ZXCVBNM")
    /** Stickers in the widest row; a cell is this fraction of the strip's width. */
    const val ROW_WIDTH = 10

    /** Stickers in [row] of a page: as many as its letter keys. */
    fun rowLength(row: Int): Int = ROW_KEYS[row].size

    /** The slot of the first sticker in [row]. */
    fun rowStart(row: Int): Int = ROW_KEYS.take(row).sumOf { it.size }

    /** The slot of [row] and [column] on a page. */
    fun slotOf(row: Int, column: Int): Int = rowStart(row) + column

    /** The row and column of [slot] on a page; null past the third row. */
    fun rowAndColumn(slot: Int): Pair<Int, Int>? {
        var rest = slot
        ROW_KEYS.forEachIndexed { row, keys ->
            if (rest < 0) return null
            if (rest < keys.size) return row to rest
            rest -= keys.size
        }
        return null
    }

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

    /** E3: the key label of the sticker in [row] and [column] of a page; null where no key is. */
    fun slotLabel(row: Int, column: Int): String? = ROW_LABELS.getOrNull(row)?.getOrNull(column)?.toString()

    /** Stickers on a page of [rows] rows: 10, 19 or 26. */
    fun pageSize(rows: Int): Int = rowStart(rows.coerceIn(1, ROW_KEYS.size))

    /** Pages for [count] stickers; at least one, which may be empty. */
    fun pageCount(count: Int, rows: Int): Int = ((count + pageSize(rows) - 1) / pageSize(rows)).coerceAtLeast(1)

    /**
     * E3: the position in the list of [slot] (see [slotOf]) on [page] of a strip of
     * [rows] rows. Stickers go along each row, then the next row, then the next page, so the first
     * ten are always Q…P on the first page.
     */
    fun positionOf(slot: Int, rows: Int, page: Int): Int = page * pageSize(rows) + slot

    /** The page that shows [position]. */
    fun pageOf(position: Int, rows: Int): Int = position.coerceAtLeast(0) / pageSize(rows)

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
                val slot = slotOf(row, column)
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
