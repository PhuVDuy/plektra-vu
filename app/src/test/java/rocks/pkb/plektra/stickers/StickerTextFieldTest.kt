package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import rocks.pkb.plektra.inputmethod.telex.VietnameseTelexProcessor
import rocks.pkb.plektra.stickers.StickerTextField.Outcome

/** E1/E2: typing a tag or a search with the hardware keys, inside the keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StickerTextFieldTest {

    private val telex = VietnameseTelexProcessor.Options()

    private fun field(withTelex: Boolean = true) = StickerTextField(telex = { if (withTelex) telex else null })

    private fun StickerTextField.type(keys: String) = keys.forEach { ch ->
        val code = if (ch == ' ') KeyEvent.KEYCODE_SPACE else KeyEvent.keyCodeFromString("KEYCODE_${ch.uppercaseChar()}")
        onKey(code, ch)
    }

    @After
    fun tearDown() {
        StickerKeyboard.keyHandler = null
        StickerKeyboard.isOpen = false
    }

    @Test
    fun `Telex works in the field`() {
        val f = field()
        f.type("meof")
        assertEquals("mèo", f.text)
        f.type(" dden")
        assertEquals("mèo đen", f.text)
    }

    @Test
    fun `without Telex letters stay as typed`() {
        val f = field(withTelex = false)
        f.type("meof")
        assertEquals("meof", f.text)
    }

    @Test
    fun `backspace deletes, also when held, Enter submits, Back and Esc cancel`() {
        val f = field()
        f.type("vui")
        assertEquals(Outcome.Changed, f.onKey(KeyEvent.KEYCODE_DEL, null))
        assertEquals(Outcome.Changed, f.onKey(KeyEvent.KEYCODE_DEL, null, repeat = true))
        assertEquals("v", f.text)
        assertEquals(Outcome.Submit, f.onKey(KeyEvent.KEYCODE_ENTER, null))
        assertEquals(Outcome.Cancel, f.onKey(KeyEvent.KEYCODE_BACK, null))
        assertEquals(Outcome.Cancel, f.onKey(KeyEvent.KEYCODE_ESCAPE, null))
        assertEquals(Outcome.Ignored, field().onKey(KeyEvent.KEYCODE_DEL, null))
    }

    @Test
    fun `a held letter types once and arrows type nothing`() {
        val f = field()
        f.onKey(KeyEvent.KEYCODE_A, 'a')
        assertEquals(Outcome.Ignored, f.onKey(KeyEvent.KEYCODE_A, 'a', repeat = true))
        assertEquals(Outcome.Ignored, f.onKey(KeyEvent.KEYCODE_DPAD_LEFT, null))
        assertEquals("a", f.text)
    }

    @Test
    fun `the field stops at its length`() {
        val f = StickerTextField(telex = { null }, maxLength = 3)
        f.type("abcd")
        assertEquals("abc", f.text)
    }

    @Test
    fun `the key the layout types is used`() {
        assertEquals('q', StickerTextField.charFor(KeyEvent.KEYCODE_Q, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Q)))
    }

    /** The heart of it: with a field open, no key of the tag reaches the app, down or up. */
    @Test
    fun `while a field takes the keys nothing reaches the app`() {
        val f = field()
        StickerKeyboard.isOpen = true
        StickerKeyboard.keyHandler = { keyCode, event ->
            f.onKey(keyCode, StickerTextField.charFor(keyCode, event), (event?.repeatCount ?: 0) > 0)
            true
        }
        val keys = listOf(KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER)
        keys.forEach { code ->
            val down = KeyEvent(KeyEvent.ACTION_DOWN, code)
            assertTrue("down $code", StickerKeyboard.onKeyDown(code, code, down, modifierHeld = false))
            if (code != KeyEvent.KEYCODE_DEL) { // a held Backspace would delete again
                val repeat = KeyEvent.changeTimeRepeat(down, down.eventTime + 500, 1)
                assertTrue("repeat $code", StickerKeyboard.onKeyDown(code, code, repeat, modifierHeld = false))
            }
            assertTrue("up $code", StickerKeyboard.onKeyUp(code))
        }
        assertEquals("mèo", f.text)

        // Closed: keys go to the app again.
        StickerKeyboard.keyHandler = null
        assertFalse(StickerKeyboard.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_A,
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A), modifierHeld = false))
        assertFalse(StickerKeyboard.onKeyUp(KeyEvent.KEYCODE_A))
    }

    @Test
    fun `a key the card lets go of goes on to the app`() {
        StickerKeyboard.isOpen = true
        StickerKeyboard.keyHandler = { _, _ -> false }
        assertFalse(StickerKeyboard.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_A,
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A), modifierHeld = false))
        assertFalse(StickerKeyboard.onKeyUp(KeyEvent.KEYCODE_A))
    }
}
