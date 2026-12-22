package rocks.pkb.plektra.cursor

/**
 * Plektra VU (F1): after the Cursor assistant moves the cursor, Telex builds only on what is typed
 * from there, not on the word that happens to stand before the cursor.
 *
 * Plektra's Telex keeps no buffer: each key rebuilds the word before the cursor. So the "buffer" is
 * kept here: [word] is what was typed since the cursor moved, or null when Telex should read the
 * text before the cursor as usual (nothing moved, or the new word ended).
 */
internal class TelexFreshWord {

    @Volatile
    var word: String? = null
        private set

    /** The cursor moved: a new word starts here. */
    @Synchronized
    fun onCursorMoved() {
        word = ""
    }

    /** What Telex should rebuild: the new word, or [textBeforeCursor] as usual. */
    fun context(textBeforeCursor: String): String = word ?: textBeforeCursor

    /** Telex replaced [replaceCount] letters at the end of [context] with [replacement]. */
    @Synchronized
    fun onRewrite(context: String, replaceCount: Int, replacement: String) {
        if (word == null) return
        word = context.dropLast(replaceCount) + replacement
    }

    /** A character was typed as it is: a letter goes on the new word, anything else ends it. */
    @Synchronized
    fun onPlain(char: Char) {
        val current = word ?: return
        word = if (char.isLetter()) current + char else null
    }

    /** Backspace: deletes in the new word; past its start, Telex reads the text as usual again. */
    @Synchronized
    fun onDelete() {
        val current = word ?: return
        word = if (current.isEmpty()) null else current.dropLast(1)
    }

    /** Space, punctuation, Enter, another field: the new word is over. */
    @Synchronized
    fun end() {
        word = null
    }
}
