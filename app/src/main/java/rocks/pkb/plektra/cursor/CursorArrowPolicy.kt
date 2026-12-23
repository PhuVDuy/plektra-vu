package rocks.pkb.plektra.cursor

import android.view.KeyEvent

/** Plektra VU (F1): what to do with an arrow key the Cursor assistant sent from the touch pad. */
internal object CursorArrowPolicy {

    enum class Action {
        /** Let it reach the app as it is. */
        PASS,
        /** Swallow it: the cursor is at the edge and the arrow would take the focus out of the field. */
        BLOCK,
        /** Selecting (or Shift is held): extend the selection that way instead. */
        SELECT,
    }

    /** Titan's own swipe keys, which Plektra may take as "delete the word". */
    const val TITAN_SWIPE_KEY = 404
    const val TITAN_SWIPE_KEY_OLD = 322

    fun isArrow(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_UP ||
        keyCode == KeyEvent.KEYCODE_DPAD_DOWN

    fun isTitanSwipeKey(keyCode: Int): Boolean = keyCode == TITAN_SWIPE_KEY || keyCode == TITAN_SWIPE_KEY_OLD

    /** Whether the key types a character (or a new line), as opposed to Backspace, arrows, Back… */
    fun types(keyCode: Int): Boolean = keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
        keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_POUND ||
        keyCode in KeyEvent.KEYCODE_GRAVE..KeyEvent.KEYCODE_AT ||
        keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN ||
        keyCode == KeyEvent.KEYCODE_COMMA || keyCode == KeyEvent.KEYCODE_PERIOD ||
        keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_PLUS

    /** Whether the arrow goes back (← ↑), toward the start of the text. */
    fun goesBack(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP

    /**
     * [atStart] / [atEnd]: the cursor (no selection) is at the start / end of the text; null when the
     * field would not say. A text field moves the cursor to the start on ↑ in the first line and to
     * the end on ↓ in the last line by itself, so the focus only leaves from the very start or end.
     */
    fun decide(
        keyCode: Int,
        selecting: Boolean,
        hasSelection: Boolean,
        atStart: Boolean?,
        atEnd: Boolean?,
    ): Action = when {
        !isArrow(keyCode) -> Action.PASS
        // An arrow with Shift never moves the focus, so selecting needs no edge check.
        selecting -> Action.SELECT
        hasSelection -> Action.PASS
        goesBack(keyCode) && atStart == true -> Action.BLOCK
        !goesBack(keyCode) && atEnd == true -> Action.BLOCK
        else -> Action.PASS
    }
}
