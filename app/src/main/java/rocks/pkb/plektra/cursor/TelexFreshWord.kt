package rocks.pkb.plektra.cursor

/**
 * Plektra VU (F1): after the Cursor assistant moves the cursor, Telex builds only on what is typed
 * from there, not on the word that happens to stand before the cursor.
 *
 * Plektra's Telex keeps no buffer: each key rebuilds the word before the cursor. So the "buffer" is
 * kept here: [word] is what was typed since the cursor moved, or null when Telex should read the
 * text before the cursor as usual (nothing moved, or the new word ended).
 *
 * Build 2: when the cursor stopped right at the end of a word and the first key is a tone key, that
 * word gets the tone ("ban" + s → "bán"), if [context] is asked to ([retoneAtWordEnd]).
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

    /**
     * Like [context], for [keyChar]. Right after the cursor moved, a tone key with the cursor at the
     * end of a word ([textAfterCursor]: what follows, null when the field would not say) edits that
     * word: the new word is dropped and Telex reads the text as usual.
     */
    @Synchronized
    fun context(
        textBeforeCursor: String,
        keyChar: Char,
        retoneAtWordEnd: Boolean,
        textAfterCursor: () -> CharSequence?,
    ): String {
        if (word == "" && retoneAtWordEnd && keyChar.lowercaseChar() in TONE_KEYS &&
            textBeforeCursor.lastOrNull()?.isLetter() == true
        ) {
            val after = textAfterCursor()
            if (after != null && (after.isEmpty() || !after[0].isLetterOrDigit())) word = null
        }
        return context(textBeforeCursor)
    }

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

    private companion object {
        /** Telex tone keys: sắc, huyền, hỏi, ngã, nặng, and z to take the tone off. */
        const val TONE_KEYS = "sfrxjz"
    }
}
