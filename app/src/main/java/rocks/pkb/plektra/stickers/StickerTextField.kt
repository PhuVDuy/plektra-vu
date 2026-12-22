package rocks.pkb.plektra.stickers

import android.content.Context
import android.view.KeyEvent
import rocks.pkb.plektra.SettingsManager
import rocks.pkb.plektra.data.layout.LayoutMappingRepository
import rocks.pkb.plektra.inputmethod.telex.TypingModeToggle
import rocks.pkb.plektra.inputmethod.telex.VietnameseTelexProcessor

/**
 * Plektra VU, batch E: a line of text typed with the hardware keys into the keyboard itself (a new
 * tag on the sticker card, the strip's search) instead of the app's text field. While it is active
 * [StickerKeyboard] gives it every key, so nothing reaches the chat behind. Telex works as in the
 * app when the Telex layout is in use ("meof" → "mèo").
 *
 * Enter submits, Back and Esc cancel, Backspace deletes (also when held), Space types a space.
 */
internal class StickerTextField(
    text: String = "",
    /** The Telex options while Telex is in use, or null to type letters as they are. */
    private val telex: () -> VietnameseTelexProcessor.Options?,
    private val maxLength: Int = MAX_LENGTH,
) {
    var text: String = text
        private set

    enum class Outcome {
        /** The text changed. */
        Changed,
        /** Enter: done typing. */
        Submit,
        /** Back or Esc: stop without keeping the text. */
        Cancel,
        /** Nothing to do with this key; it still goes no further. */
        Ignored,
    }

    /**
     * One key press. [char] is what the key types in the keyboard's layout (null for keys that
     * type nothing); [repeat] is true for the repeats of a held key.
     */
    fun onKey(keyCode: Int, char: Char?, repeat: Boolean = false): Outcome {
        if (repeat && keyCode != KeyEvent.KEYCODE_DEL) return Outcome.Ignored
        return when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Outcome.Submit
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> Outcome.Cancel
            KeyEvent.KEYCODE_DEL -> {
                if (text.isEmpty()) return Outcome.Ignored
                val cut = text.offsetByCodePoints(text.length, -1)
                text = text.substring(0, cut)
                Outcome.Changed
            }
            KeyEvent.KEYCODE_SPACE -> type(' ')
            else -> if (char == null || char.isISOControl()) Outcome.Ignored else type(char)
        }
    }

    private fun type(char: Char): Outcome {
        val options = telex()
        val rewrite = if (options != null) VietnameseTelexProcessor.rewrite(text, char, options) else null
        val updated = if (rewrite != null) {
            text.dropLast(rewrite.replaceCount.coerceAtMost(text.length)) + rewrite.replacement
        } else {
            text + char
        }
        if (updated.length > maxLength) return Outcome.Ignored
        text = updated
        return Outcome.Changed
    }

    companion object {
        const val MAX_LENGTH = 40

        /** The Telex options the keyboard uses now, or null when the layout is not Telex. */
        fun telexOptions(context: Context): VietnameseTelexProcessor.Options? {
            if (!TypingModeToggle.telexActive) return null
            return VietnameseTelexProcessor.Options(
                toneStyle = if (SettingsManager.isVietnameseTelexModernTonesEnabled(context)) {
                    VietnameseTelexProcessor.ToneStyle.MODERN
                } else {
                    VietnameseTelexProcessor.ToneStyle.CLASSIC
                },
                standaloneW = SettingsManager.isVietnameseTelexStandaloneWEnabled(context),
                spellCheck = SettingsManager.isVietnameseTelexSpellCheckEnabled(context),
            )
        }

        /** What [keyCode] types in the keyboard's layout, as the keyboard itself would type it. */
        fun charFor(keyCode: Int, event: KeyEvent?): Char? {
            val shift = event?.isShiftPressed == true
            if (event?.isAltPressed == true) {
                return event.getUnicodeChar(event.metaState).takeIf { it != 0 }?.toChar()
            }
            return LayoutMappingRepository.getCharacter(keyCode, shift)
                ?: event?.unicodeChar?.takeIf { it != 0 }?.toChar()
        }
    }
}
