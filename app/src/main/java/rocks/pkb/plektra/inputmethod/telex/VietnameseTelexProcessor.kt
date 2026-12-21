package rocks.pkb.plektra.inputmethod.telex

import java.text.Normalizer

/**
 * Telex for Vietnamese, rebuilt for the whole word on every key.
 *
 * The word before the cursor is turned back into the Telex keys that produce it
 * ("người" → "ngwowf"), the new key is added, and the word is composed again from
 * scratch: letters with their vowel marks first, the tone mark placed last by the
 * spelling rules. Keys can therefore come in any order ("burooi", "nguoifw" → buổi,
 * người), and nothing is remembered between keys, so cursor moves, backspace and
 * editors that change the text cannot leave the processor out of step.
 *
 * A word that is not a Vietnamese syllable comes back exactly as typed ("windows").
 * Repeating a key undoes it ("tass" → "tas", "aaa" → "aa"); the rest of that word
 * is then typed as is.
 */
internal object VietnameseTelexProcessor {
    const val VIETNAMESE_TELEX_LAYOUT_ID = "vietnamese_telex_qwerty"

    data class Rewrite(
        val replaceCount: Int,
        val replacement: String,
        /**
         * Plektra VU: the word had marks and is no longer a syllable, so it goes back to the
         * keys that typed it ("người" + m → "ngwowfm"). A held key can wait for its release.
         */
        val restoresKeys: Boolean = false,
    )

    /** Where the tone goes on oa, oe and uy without a final consonant. */
    enum class ToneStyle {
        /** hòa, hòe, thúy */
        CLASSIC,

        /** hoà, hoè, thuý */
        MODERN,
    }

    data class Options(
        val toneStyle: ToneStyle = ToneStyle.CLASSIC,
        /** A w that follows no a, o or u becomes ư (tw → tư); ww gives w. */
        val standaloneW: Boolean = true,
        /**
         * Plektra VU (item 1): a word that is not a Vietnamese syllable comes back as typed.
         * Off, marks go on any word with a vowel ("qaays" → qấy, for teencode).
         */
        val spellCheck: Boolean = true,
    )

    fun isActiveForLayout(layoutName: String?): Boolean = layoutName == VIETNAMESE_TELEX_LAYOUT_ID

    /**
     * How to change the text before the cursor for [keyChar], or null when the key
     * should be typed as usual.
     */
    fun rewrite(textBeforeCursor: String, keyChar: Char, options: Options = Options()): Rewrite? {
        if (keyChar !in 'a'..'z' && keyChar !in 'A'..'Z') return null

        val word = textBeforeCursor.substring(findWordStart(textBeforeCursor))
        val typedAsIs = word + keyChar
        val keys = keysFor(word, options)
        val composed = if (keys != null && sameWord(compose(keys, options), word)) {
            compose(keys + keyChar, options)
        } else {
            // Text we cannot rebuild (pasted, or a word that was undone): leave it alone.
            typedAsIs
        }
        if (composed == typedAsIs) return null

        val common = word.commonPrefixWith(composed).length
        return Rewrite(
            replaceCount = word.length - common,
            replacement = composed.substring(common),
            restoresKeys = keys != null && keys != word && composed == keys + keyChar,
        )
    }

    /** The text that [keys] produce when typed into an empty word. */
    internal fun compose(keys: String, options: Options = Options()): String {
        val word = Word(options)
        for ((index, key) in keys.withIndex()) {
            if (word.undone != null) {
                word.undone!!.append(key)
                continue
            }
            word.type(key)
            if (word.undone == null && !word.isPossibleSyllable()) return keys
        }
        if (word.undone == null && word.isLoneWow()) return keys
        return word.undone?.toString() ?: word.render()
    }

    private fun findWordStart(text: String): Int {
        var i = text.length
        while (i > 0 && text[i - 1].isLetter()) i--
        return i
    }

    // ---- Turning text back into keys ----------------------------------------------

    private val toneKeyByMark = mapOf(
        ACUTE to 's', GRAVE to 'f', HOOK to 'r', TILDE to 'x', DOT to 'j',
    )

    /** Telex keys that type [word], or null if it has letters Telex cannot produce. */
    private fun keysFor(word: String, options: Options): String? {
        val keys = StringBuilder()
        var toneKey: Char? = null
        var previousIsVowel = false
        for (ch in word) {
            val parts = Glyph.of(ch) ?: return null
            if (parts.tone != null) {
                if (toneKey != null) return null
                toneKey = toneKeyByMark.getValue(parts.tone)
            }
            val base = if (parts.upper) parts.base.uppercaseChar() else parts.base
            when (parts.mark) {
                Mark.NONE -> keys.append(base)
                Mark.STROKE -> keys.append(base).append(base)
                Mark.HAT -> keys.append(base).append(base)
                Mark.BREVE -> keys.append(base).append(if (parts.upper) 'W' else 'w')
                Mark.HORN -> when {
                    parts.base == 'u' && options.standaloneW && !previousIsVowel ->
                        keys.append(if (parts.upper) 'W' else 'w')
                    else -> keys.append(base).append(if (parts.upper) 'W' else 'w')
                }
            }
            previousIsVowel = parts.base in VOWELS && parts.mark != Mark.STROKE
        }
        toneKey?.let { keys.append(it) }
        return keys.toString()
    }

    /** Same letters and tone; the tone may sit on another vowel (hoà and hòa). */
    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length != b.length) return false
        return stripTone(a) == stripTone(b) && toneOf(a) == toneOf(b)
    }

    private fun stripTone(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).filterNot { it in TONE_MARKS }

    private fun toneOf(s: String): Char? =
        Normalizer.normalize(s, Normalizer.Form.NFD).firstOrNull { it in TONE_MARKS }

    // ---- Composing ----------------------------------------------------------------

    private enum class Mark { NONE, HAT, BREVE, HORN, STROKE }

    private class Letter(
        var base: Char,
        val upper: Boolean,
        var mark: Mark = Mark.NONE,
        /** ư typed as a lone w: undoing it gives back w, not uw. */
        val fromW: Boolean = false,
    ) {
        val isVowel: Boolean get() = base in VOWELS && mark != Mark.STROKE
    }

    private class Word(private val options: Options) {
        val letters = mutableListOf<Letter>()
        var tone: Char? = null

        /** Set once a key undid a transformation: the word is plain text from then on. */
        var undone: StringBuilder? = null

        fun type(key: Char) {
            val lower = key.lowercaseChar()
            val tone = TONE_BY_KEY[lower]
            when {
                tone != null && letters.any { it.isVowel } -> typeTone(key, tone)
                lower == 'z' && (this.tone != null || letters.any { it.mark != Mark.NONE }) -> {
                    this.tone = null
                    letters.forEach { it.mark = Mark.NONE }
                }
                lower == 'd' && letters.firstOrNull()?.base == 'd' -> typeD(key)
                lower == 'a' || lower == 'e' || lower == 'o' -> typeHat(key)
                lower == 'w' -> typeW(key)
                else -> append(key)
            }
        }

        private fun append(key: Char) {
            letters += Letter(key.lowercaseChar(), key.isUpperCase())
        }

        private fun undo(appendKey: Char?) {
            undone = StringBuilder(render()).apply { appendKey?.let { append(it) } }
        }

        private fun typeTone(key: Char, mark: Char) {
            if (tone == mark) {
                tone = null
                undo(key)
            } else {
                tone = mark
            }
        }

        private fun typeD(key: Char) {
            val first = letters.first()
            if (first.mark == Mark.NONE) {
                first.mark = Mark.STROKE
            } else {
                undo(key) // đ + d: keep đ, type the d
            }
        }

        private fun typeHat(key: Char) {
            val base = key.lowercaseChar()
            for (i in nucleus().reversed()) {
                val letter = letters[i]
                if (letter.base != base) continue
                if (letter.mark == Mark.HAT) {
                    letter.mark = Mark.NONE
                    undo(key)
                    return
                }
                // Only where the hat makes sense: in ngoeo the last o is a new vowel, not ô.
                if (tryMark(i, Mark.HAT)) return
            }
            append(key)
        }

        /** Gives letter [i] the [mark] if the word stays a possible syllable. */
        private fun tryMark(i: Int, mark: Mark): Boolean {
            val before = letters[i].mark
            letters[i].mark = mark
            if (isPossibleSyllable()) return true
            letters[i].mark = before
            return false
        }

        private fun typeW(key: Char) {
            val nucleus = nucleus()
            if (nucleus.isEmpty()) {
                if (options.standaloneW) {
                    letters += Letter('u', key.isUpperCase(), Mark.HORN, fromW = true)
                } else {
                    append(key)
                }
                return
            }

            // u + o anywhere in the vowels: w gives the o its horn (uơ, ưo → ươ). With more
            // letters after it, render() turns uơ into ươ (nguowif → người, thuowr → thuở).
            val uo = nucleus.zipWithNext().firstOrNull { (u, o) -> letters[u].base == 'u' && letters[o].base == 'o' }
            if (uo != null && letters[uo.second].mark in O_HORNABLE) {
                letters[uo.second].mark = Mark.HORN
                return
            }

            val marked = nucleus.filter { letters[it].mark == Mark.HORN || letters[it].mark == Mark.BREVE }
            if (marked.isNotEmpty()) {
                // A second w takes the horns and breves off again.
                var wordW = false
                for (i in marked.sortedDescending()) {
                    if (letters[i].fromW) {
                        letters[i] = Letter('w', letters[i].upper)
                        wordW = true
                    } else {
                        letters[i].mark = Mark.NONE
                    }
                }
                undo(if (wordW) null else key)
                return
            }

            // ơ, then ư, then ă, wherever the result can still be Vietnamese (oa + w → oă).
            val candidates = listOf('o' to Mark.HORN, 'u' to Mark.HORN, 'a' to Mark.BREVE).flatMap { (base, mark) ->
                nucleus.filter { letters[it].base == base }.map { it to mark }
            }
            if (candidates.isEmpty()) {
                append(key)
                return
            }
            if (candidates.none { (i, mark) -> tryMark(i, mark) }) {
                val (i, mark) = candidates.first()
                letters[i].mark = mark // not Vietnamese: the word comes back as typed
            }
        }

        // ---- Syllable structure ---------------------------------------------------

        private class Parts(val onsetEnd: Int, val nucleusEnd: Int)

        /** Onset, then the vowels (without the u of qu and the i of gi), then the rest. */
        private fun parts(): Parts {
            var onsetEnd = 0
            while (onsetEnd < letters.size && !letters[onsetEnd].isVowel) onsetEnd++
            var nucleusEnd = onsetEnd
            while (nucleusEnd < letters.size && letters[nucleusEnd].isVowel) nucleusEnd++
            val onset = onsetText(0, onsetEnd)
            if (onsetEnd < nucleusEnd) {
                val first = letters[onsetEnd]
                if (onset == "q" && first.base == 'u' && first.mark == Mark.NONE) onsetEnd++
                else if (onset == "g" && first.base == 'i' && first.mark == Mark.NONE && nucleusEnd - onsetEnd >= 2) onsetEnd++
            }
            return Parts(onsetEnd, nucleusEnd)
        }

        fun nucleus(): List<Int> = parts().let { (it.onsetEnd until it.nucleusEnd).toList() }

        private fun onsetText(from: Int, to: Int): String = buildString {
            for (i in from until to) {
                val l = letters[i]
                append(if (l.mark == Mark.STROKE) 'đ' else l.base)
            }
        }

        /** Could this still be (the start of) a Vietnamese syllable? */
        fun isPossibleSyllable(): Boolean {
            if (!options.spellCheck) return true
            val parts = parts()
            val onset = onsetText(0, parts.onsetEnd)
            val nucleus = (parts.onsetEnd until parts.nucleusEnd).map { letters[it] }
            val coda = letters.subList(parts.nucleusEnd, letters.size)

            if (nucleus.isEmpty() && coda.isEmpty()) return ONSETS.any { it.startsWith(onset) }
            if (onset !in ONSETS) return false
            if (letters.withIndex().any { (i, l) -> l.mark == Mark.STROKE && i != 0 }) return false
            if (coda.isEmpty()) return NUCLEI.any { fits(nucleus, it, prefix = true) }
            if (nucleus.isEmpty() || coda.any { it.isVowel || it.mark != Mark.NONE }) return false
            val codaText = coda.joinToString("") { it.base.toString() }
            if (CODAS.none { it.startsWith(codaText) }) return false
            return NUCLEI_BEFORE_CODA.any { fits(nucleus, it, prefix = false) }
        }

        /** Letters match [target] where they carry a mark; unmarked letters may get one later. */
        private fun fits(vowels: List<Letter>, target: String, prefix: Boolean): Boolean {
            if (vowels.size > target.length || (!prefix && vowels.size != target.length)) return false
            return vowels.withIndex().all { (i, letter) ->
                val glyph = Glyph.of(target[i]) ?: return@all false
                letter.base == glyph.base && (letter.mark == Mark.NONE || letter.mark == glyph.mark)
            }
        }

        // ---- Output ---------------------------------------------------------------

        /**
         * ưo and uơ with more letters after them can only be ươ: Vietnamese has ươ before a
         * final consonant, i or u, and never ưo or uơ there (nguwoif, nuowc → người, nước).
         * Without anything after, uơ stays so thuở, huơ and quơ can be typed.
         */
        private fun completeUoHorns() {
            val parts = parts()
            for (u in parts.onsetEnd until parts.nucleusEnd - 1) {
                val o = u + 1
                if (o + 1 >= letters.size || letters[u].base != 'u' || letters[o].base != 'o') continue
                val marks = setOf(letters[u].mark, letters[o].mark)
                if (marks == setOf(Mark.HORN, Mark.NONE)) {
                    letters[u].mark = Mark.HORN
                    letters[o].mark = Mark.HORN
                }
            }
        }

        /** "wow" typed on its own is the English word, not ươ. */
        fun isLoneWow(): Boolean =
            tone == null && letters.size == 2 && letters[0].fromW &&
                letters[1].base == 'o' && letters[1].mark == Mark.HORN

        fun render(): String {
            completeUoHorns()
            val toneAt = tone?.let { toneTarget() }
            return buildString {
                letters.forEachIndexed { i, letter ->
                    append(letter.toText(if (i == toneAt) tone else null))
                }
            }
        }

        private fun toneTarget(): Int? {
            val parts = parts()
            val nucleus = (parts.onsetEnd until parts.nucleusEnd).toList()
            if (nucleus.isEmpty()) return letters.indexOfLast { it.isVowel }.takeIf { it >= 0 }
            if (nucleus.size == 1) return nucleus[0]

            val marked = nucleus.filter { letters[it].mark != Mark.NONE }
            if (marked.isNotEmpty()) {
                // ươ: the tone goes on ơ (người, thưở).
                val horned = marked.zipWithNext().firstOrNull { (u, o) ->
                    letters[u].base == 'u' && letters[o].base == 'o' && o == u + 1
                }
                return horned?.second ?: marked.last()
            }
            if (nucleus.size >= 3) return nucleus[1] // ngoài, khuỷu
            val hasCoda = parts.nucleusEnd < letters.size
            if (hasCoda) return nucleus[1] // hoàng, toán
            val pair = "${letters[nucleus[0]].base}${letters[nucleus[1]].base}"
            if (pair in STYLE_PAIRS && options.toneStyle == ToneStyle.MODERN) return nucleus[1]
            return nucleus[0] // hòa, của, mùa, kìa, hai
        }

        private fun Letter.toText(toneMark: Char?): String {
            if (mark == Mark.STROKE) return if (upper) "Đ" else "đ"
            val decomposed = StringBuilder().append(base)
            when (mark) {
                Mark.HAT -> decomposed.append(CIRCUMFLEX)
                Mark.BREVE -> decomposed.append(BREVE)
                Mark.HORN -> decomposed.append(HORN)
                else -> Unit
            }
            toneMark?.let { decomposed.append(it) }
            val text = Normalizer.normalize(decomposed, Normalizer.Form.NFC)
            return if (upper) text.uppercase() else text
        }
    }

    // ---- Characters ---------------------------------------------------------------

    /** One character split into a base letter, its vowel mark and its tone. */
    private class Glyph(val base: Char, val mark: Mark, val tone: Char?, val upper: Boolean) {
        companion object {
            fun of(ch: Char): Glyph? {
                val upper = ch.isUpperCase()
                val lower = ch.lowercaseChar()
                if (lower == 'đ') return Glyph('d', Mark.STROKE, null, upper)
                val nfd = Normalizer.normalize(lower.toString(), Normalizer.Form.NFD)
                val base = nfd.first()
                if (base !in 'a'..'z') return null
                var mark = Mark.NONE
                var tone: Char? = null
                for (m in nfd.drop(1)) {
                    when (m) {
                        CIRCUMFLEX -> mark = Mark.HAT
                        BREVE -> mark = Mark.BREVE
                        HORN -> mark = Mark.HORN
                        in TONE_MARKS -> tone = m
                        else -> return null
                    }
                }
                return Glyph(base, mark, tone, upper)
            }
        }
    }

    private const val ACUTE = '\u0301'
    private const val GRAVE = '\u0300'
    private const val HOOK = '\u0309'
    private const val TILDE = '\u0303'
    private const val DOT = '\u0323'
    private const val BREVE = '\u0306'
    private const val CIRCUMFLEX = '\u0302'
    private const val HORN = '\u031B'

    private val TONE_MARKS = setOf(ACUTE, GRAVE, HOOK, TILDE, DOT)
    private val TONE_BY_KEY = mapOf('s' to ACUTE, 'f' to GRAVE, 'r' to HOOK, 'x' to TILDE, 'j' to DOT)
    private val VOWELS = setOf('a', 'e', 'i', 'o', 'u', 'y')
    /** In uo, uô, ưo and ưô the o takes the horn from w; in uơ and ươ w undoes it. */
    private val O_HORNABLE = setOf(Mark.NONE, Mark.HAT)
    private val STYLE_PAIRS = setOf("oa", "oe", "uy")

    private val ONSETS = setOf(
        "", "b", "c", "ch", "d", "đ", "g", "gh", "gi", "h", "k", "kh", "l", "m", "n", "ng", "ngh",
        "nh", "p", "ph", "qu", "r", "s", "t", "th", "tr", "v", "x",
    )
    private val CODAS = setOf("c", "ch", "m", "n", "ng", "nh", "p", "t")

    /** Vowel groups of Vietnamese syllables. */
    private val NUCLEI = listOf(
        "a", "ă", "â", "e", "ê", "i", "o", "ô", "ơ", "u", "ư", "y",
        "ai", "ao", "au", "ay", "âu", "ây", "eo", "êu", "ia", "iê", "iu", "oa", "oă", "oe", "oi",
        "ôi", "ơi", "oo", "ua", "uâ", "uê", "ui", "uô", "uơ", "uy", "ưa", "ưi", "ươ", "ưu", "yê",
        "oai", "oay", "oao", "oeo", "uây", "uôi", "ươi", "ươu", "uya", "uyê", "uyu", "iêu", "yêu",
    )

    /** Vowel groups that can be followed by a final consonant. */
    private val NUCLEI_BEFORE_CODA = listOf(
        "a", "ă", "â", "e", "ê", "i", "o", "ô", "ơ", "u", "ư", "y",
        "iê", "yê", "uô", "ươ", "oa", "oă", "oe", "uâ", "uê", "uy", "oo", "uyê",
    )
}
