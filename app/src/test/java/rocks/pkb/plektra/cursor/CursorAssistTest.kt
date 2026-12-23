package rocks.pkb.plektra.cursor

import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import rocks.pkb.plektra.cursor.CursorModeTracker.Mode
import rocks.pkb.plektra.inputmethod.telex.VietnameseTelexProcessor

/** F1: the source "Unihertz", alongside its Cursor assistant (notes/con-tro-thiet-ke.md). F2: [CursorOwnModeTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CursorAssistTest {

    private val span = 1440f

    @Before
    fun setUp() = CursorAssist.useSource(CursorModeTracker.Source.UNIHERTZ)

    @After
    fun tearDown() {
        CursorAssist.onFieldChanged()
        CursorAssist.useSource(CursorModeTracker.Source.PLEKTRA)
    }

    private fun unihertz(onTimeoutMs: Long = CursorModeTracker.ON_TIMEOUT_MS) =
        CursorModeTracker(CursorModeTracker.Source.UNIHERTZ, onTimeoutMs = onTimeoutMs)

    // ---- The mode, and which swipes are the Cursor assistant's ----

    /** A swipe from ([x0], [y0]) to ([x1], [y1]) starting at [t0]; [arrows] arrows come halfway. */
    private fun CursorModeTracker.swipe(x0: Float, y0: Float, x1: Float, y1: Float, t0: Long, arrows: Int = 0, ms: Long = 300L): Boolean {
        onTouchDown(t0, x0, y0)
        onTouchMove((x0 + x1) / 2, (y0 + y1) / 2)
        repeat(arrows) { onArrow(t0 + ms / 2 + it) }
        onTouchMove(x1, y1)
        return onTouchUp(t0 + ms, x1, y1, span)
    }

    private fun CursorModeTracker.tap(t0: Long, x: Float = 700f, y: Float = 900f, slide: Float = 0f): Boolean =
        swipe(x, y, x, y + slide, t0, ms = 100L)

    @Test
    fun `a swipe that brought arrows from the touch pad is the Cursor assistant's`() {
        val tracker = unihertz()
        assertTrue(tracker.swipe(800f, 1200f, 820f, 500f, t0 = 10_000L, arrows = 3))
        assertEquals(Mode.ON, tracker.mode)
    }

    @Test
    fun `a swipe with no arrow is Plektra's while the mode is off`() {
        val tracker = unihertz()
        assertFalse(tracker.swipe(800f, 1200f, 800f, 500f, t0 = 10_000L))
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `any swipe while the mode is on is the Cursor assistant's, even before its first arrow`() {
        val tracker = unihertz()
        tracker.onArrow(10_000L)
        assertTrue(tracker.swipe(800f, 900f, 830f, 880f, t0 = 11_000L))
        assertEquals(Mode.ON, tracker.mode)
    }

    @Test
    fun `a double tap shows the mode early, the first arrow confirms it, another double tap ends it`() {
        val tracker = unihertz()
        tracker.tap(10_000L)
        tracker.tap(10_250L)
        assertEquals(Mode.MAYBE, tracker.mode)
        tracker.swipe(700f, 900f, 1300f, 900f, t0 = 11_000L, arrows = 5)
        assertEquals(Mode.ON, tracker.mode)
        tracker.tap(13_000L)
        tracker.tap(13_220L)
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `taps that slide up to about 100 px still make a double tap, as with Unihertz`() {
        val tracker = unihertz()
        tracker.tap(10_000L, slide = 63f)
        tracker.tap(10_210L, slide = 97f)
        assertEquals(Mode.MAYBE, tracker.mode)
    }

    @Test
    fun `typing the same key twice is no double tap`() {
        val tracker = unihertz()
        // Pressing a key touches the pad as well: "oo".
        tracker.onHardKey(10_000L)
        tracker.tap(10_010L)
        tracker.onTouchDown(10_200L, 700f, 900f)
        tracker.onHardKey(10_230L)
        tracker.onTouchUp(10_300L, 700f, 900f, span)
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `taps too far apart are no double tap`() {
        val tracker = unihertz()
        tracker.tap(10_000L)
        tracker.tap(10_600L)
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `the mode corrects itself when it was not confirmed or no longer moves anything`() {
        val tracker = unihertz(onTimeoutMs = 30_000L)
        tracker.tap(10_000L)
        tracker.tap(10_200L)
        tracker.refresh(12_000L)
        assertEquals(Mode.MAYBE, tracker.mode)
        tracker.refresh(13_400L)
        assertEquals(Mode.OFF, tracker.mode)

        tracker.onArrow(20_000L)
        tracker.refresh(40_000L)
        assertEquals(Mode.ON, tracker.mode)
        tracker.refresh(50_100L)
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `the mark stays 60 seconds without an arrow by default`() {
        val tracker = unihertz()
        tracker.onArrow(10_000L)
        tracker.refresh(69_000L)
        assertEquals(Mode.ON, tracker.mode)
        tracker.refresh(70_100L)
        assertEquals(Mode.OFF, tracker.mode)
    }

    @Test
    fun `a long swipe that moved no cursor ends the mode, and is itself still left alone`() {
        val tracker = unihertz()
        tracker.onArrow(10_000L)
        // A short swipe with no arrow says nothing.
        assertTrue(tracker.swipe(700f, 900f, 760f, 900f, t0 = 11_000L))
        assertEquals(Mode.ON, tracker.mode)
        assertTrue(tracker.swipe(700f, 1200f, 700f, 600f, t0 = 12_000L))
        assertEquals(Mode.OFF, tracker.mode)
        assertFalse(tracker.swipe(700f, 1200f, 700f, 600f, t0 = 13_000L))
    }

    @Test
    fun `Titan's swipe key belongs to the Cursor assistant only in its swipes`() {
        val tracker = unihertz()
        assertFalse(tracker.inCursorSwipe(10_000L))
        tracker.onTouchDown(20_000L, 700f, 900f)
        tracker.onArrow(20_150L)
        assertTrue(tracker.inCursorSwipe(20_400L))
        tracker.onTouchUp(20_420L, 1400f, 900f, span)
        tracker.onFieldChangedForTest()
        assertTrue(tracker.inCursorSwipe(20_430L))
        assertFalse(tracker.inCursorSwipe(25_000L))
    }

    private fun CursorModeTracker.onFieldChangedForTest() = reset()

    // ---- Through CursorAssist: gestures, Titan's swipe key, arrows ----

    private fun key(code: Int, time: Long = 10_000L) = KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0)

    @Test
    fun `the lift of a swipe that brought arrows is taken from Plektra's gestures`() {
        assertFalse(CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 800f, 1200f, span, 10_000L))
        assertFalse(CursorAssist.handleTouch(MotionEvent.ACTION_MOVE, 800f, 900f, span, 10_100L))
        CursorAssist.handleKeyDown(KeyEvent.KEYCODE_DPAD_UP, key(KeyEvent.KEYCODE_DPAD_UP, 10_150L), fromPad = true, ic = null, shiftHeld = false)
        assertFalse(CursorAssist.handleTouch(MotionEvent.ACTION_MOVE, 800f, 500f, span, 10_200L))
        assertTrue(CursorAssist.handleTouch(MotionEvent.ACTION_UP, 800f, 500f, span, 10_300L))
    }

    @Test
    fun `a swipe up with no arrow is left to Plektra, which picks the suggestion`() {
        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 800f, 1200f, span, 10_000L)
        CursorAssist.handleTouch(MotionEvent.ACTION_MOVE, 800f, 500f, span, 10_200L)
        assertFalse(CursorAssist.handleTouch(MotionEvent.ACTION_UP, 800f, 500f, span, 10_300L))
    }

    @Test
    fun `Titan's swipe key 404 is swallowed in the Cursor assistant's swipe, kept otherwise`() {
        val swipeKey = CursorArrowPolicy.TITAN_SWIPE_KEY
        assertFalse(CursorAssist.handleKeyDown(swipeKey, key(swipeKey, 5_000L), fromPad = true, ic = null, shiftHeld = false))

        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 700f, 900f, span, 10_000L)
        CursorAssist.handleKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, key(KeyEvent.KEYCODE_DPAD_RIGHT, 10_200L), fromPad = true, ic = null, shiftHeld = false)
        assertTrue(CursorAssist.handleKeyDown(swipeKey, key(swipeKey, 10_480L), fromPad = true, ic = null, shiftHeld = false))
        assertTrue(CursorAssist.onKeyUp(swipeKey))
        assertFalse(CursorAssist.onKeyUp(swipeKey))
    }

    /** A field with [text] and the cursor (or selection) at [start]..[end]; keys sent to it are kept. */
    private class Field(text: String, start: Int, end: Int = start) :
        BaseInputConnection(View(ApplicationProvider.getApplicationContext()), true) {
        private val editable = SpannableStringBuilder(text).also { Selection.setSelection(it, start, end) }
        val sent = mutableListOf<KeyEvent>()
        override fun getEditable(): Editable = editable
        override fun sendKeyEvent(event: KeyEvent): Boolean {
            sent += event
            return true
        }
    }

    private var selections = 0

    private fun arrow(code: Int, field: Field, shift: Boolean = false): Boolean =
        CursorAssist.handleKeyDown(code, key(code), fromPad = true, ic = field, shiftHeld = shift, onSelect = { selections++ })

    @Test
    fun `arrows in the middle of the text reach the app as they are`() {
        val field = Field("Dòng một\nDòng hai", 5)
        for (code in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) {
            assertFalse(arrow(code, field))
        }
        assertTrue(field.sent.isEmpty())
    }

    @Test
    fun `the cursor stays in the field at the start and at the end of the text`() {
        val atStart = Field("abc", 0)
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_LEFT, atStart))
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_UP, atStart))
        assertFalse(arrow(KeyEvent.KEYCODE_DPAD_RIGHT, atStart))
        val atEnd = Field("abc", 3)
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_RIGHT, atEnd))
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_DOWN, atEnd))
        assertFalse(arrow(KeyEvent.KEYCODE_DPAD_LEFT, atEnd))
        // ↑ in the first line away from the start: the field moves the cursor to the start itself.
        assertFalse(arrow(KeyEvent.KEYCODE_DPAD_UP, Field("abc\ndef", 2)))
        // With a selection the arrow only collapses it.
        assertFalse(arrow(KeyEvent.KEYCODE_DPAD_LEFT, Field("abc", 0, 2)))
        assertTrue(atStart.sent.isEmpty() && atEnd.sent.isEmpty())
    }

    @Test
    fun `Shift held turns the arrow into Shift plus the arrow, which selects`() {
        val field = Field("abc def", 3)
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_RIGHT, field, shift = true))
        assertEquals(
            listOf(
                KeyEvent.ACTION_DOWN to KeyEvent.KEYCODE_SHIFT_LEFT,
                KeyEvent.ACTION_DOWN to KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.ACTION_UP to KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.ACTION_UP to KeyEvent.KEYCODE_SHIFT_LEFT,
            ),
            field.sent.map { it.action to it.keyCode },
        )
        assertTrue(field.sent[1].isShiftPressed)
        // Shift counts as used, so it will not capitalise the next letter.
        assertEquals(1, selections)
        assertTrue(CursorAssist.onKeyUp(KeyEvent.KEYCODE_DPAD_RIGHT))
        // At the very start too: with Shift the focus never leaves.
        assertTrue(arrow(KeyEvent.KEYCODE_DPAD_LEFT, Field("abc", 0), shift = true))
    }

    // ---- F1b: Shift pressed alone turns selecting on and off ----

    /**
     * A text field that handles the keys sent to it as Android's ArrowKeyMovementMethod does: the
     * Shift key it was sent decides whether an arrow moves the selection's moving end or drops the
     * selection. (The real one needs a text layout, which these tests do not have on every machine.)
     */
    private class LiveField(text: String, cursor: Int) {
        val text = SpannableStringBuilder(text).also { Selection.setSelection(it, cursor) }
        private var shiftDown = false
        val ic = object : BaseInputConnection(View(ApplicationProvider.getApplicationContext()), true) {
            override fun getEditable(): Editable = this@LiveField.text
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                onKey(event)
                return true
            }
        }
        fun onKey(event: KeyEvent) {
            val down = event.action == KeyEvent.ACTION_DOWN
            if (event.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT) shiftDown = down
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                else -> return
            }
            if (!down) return
            val (start, end) = selection
            when {
                shiftDown -> Selection.extendSelection(text, (end + step).coerceIn(0, text.length))
                start != end -> Selection.setSelection(text, if (step > 0) maxOf(start, end) else minOf(start, end))
                else -> Selection.setSelection(text, (end + step).coerceIn(0, text.length))
            }
        }
        /** The anchor and the moving end. */
        val selection get() = Selection.getSelectionStart(text) to Selection.getSelectionEnd(text)
        val selected get() = selection.let { (a, b) -> text.substring(minOf(a, b), maxOf(a, b)) }
    }

    private var time = 20_000L

    private fun padArrow(code: Int, field: LiveField, repeat: Int = 0): Boolean {
        time += 50L
        val event = KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, repeat)
        val taken = CursorAssist.handleKeyDown(code, event, fromPad = true, ic = field.ic, shiftHeld = false)
        if (!taken) field.onKey(event)
        CursorAssist.onKeyUp(code, time)
        return taken
    }

    /** A swipe sideways of about [chars] characters (F2: while selecting Plektra makes the arrows). */
    private fun swipeSelect(chars: Int, field: LiveField) {
        val step = CursorSwiper.CHAR_SHARE * span * if (chars < 0) -1 else 1
        fun touch(action: Int, x: Float): Boolean {
            time += 100L
            return CursorAssist.handleTouch(action, x, 900f, span, time) { field.ic }
        }
        touch(MotionEvent.ACTION_DOWN, 700f)
        for (i in 1..Math.abs(chars)) touch(MotionEvent.ACTION_MOVE, 700f + step * (i + 0.3f))
        assertTrue("no gesture of Plektra's", touch(MotionEvent.ACTION_UP, 700f + step * (Math.abs(chars) + 0.3f)))
    }

    private val givenBack = mutableListOf<Int>()

    private fun down(code: Int, field: LiveField, shiftSelects: Boolean = true): Boolean {
        time += 50L
        return CursorAssist.handleKeyDown(
            code, key(code, time), fromPad = false, ic = field.ic, shiftHeld = false,
            shiftSelects = shiftSelects, giveShiftBack = { shift, _ -> givenBack += shift },
        )
    }

    private fun up(code: Int): Boolean {
        time += 50L
        return CursorAssist.onKeyUp(code, time)
    }

    private val shift = KeyEvent.KEYCODE_SHIFT_LEFT
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val left = KeyEvent.KEYCODE_DPAD_LEFT

    @Test
    fun `Shift pressed alone in cursor mode turns selecting on, again off, and is never seen`() {
        val field = LiveField("một hai ba", 4)
        padArrow(right, field)
        assertEquals(5 to 5, field.selection)
        assertTrue(down(shift, field))
        assertFalse("only once it is released", CursorAssist.tracker.selecting)
        assertTrue(up(shift))
        assertTrue(CursorAssist.tracker.selecting)
        swipeSelect(2, field)
        assertEquals("ai", field.selected)
        assertTrue("an arrow of Unihertz's is not counted twice", padArrow(right, field))
        assertEquals("ai", field.selected)
        assertTrue("the swipe did not end selecting", CursorAssist.tracker.selecting)
        assertTrue(down(shift, field))
        assertTrue(up(shift))
        assertFalse(CursorAssist.tracker.selecting)
        assertEquals("Unihertz's mode has probably ended with Shift", Mode.OFF, CursorAssist.tracker.mode)
        assertEquals("the selection stays, to copy or cut", "ai", field.selected)
        // The next arrow is an ordinary one again.
        assertFalse(padArrow(right, field))
        assertEquals("", field.selected)
        assertTrue(givenBack.isEmpty())
    }

    @Test
    fun `the selection grows, shrinks and turns over at its anchor`() {
        val field = LiveField("0123456789", 4)
        padArrow(right, field) // the cursor at 5
        down(shift, field); up(shift)
        swipeSelect(3, field)
        assertEquals(5 to 8, field.selection)
        swipeSelect(-2, field)
        assertEquals(5 to 6, field.selection)
        swipeSelect(-4, field)
        assertEquals(5 to 2, field.selection)
        assertEquals("234", field.selected)
    }

    @Test
    fun `selecting can start from the faint mark, which it makes sure`() {
        val tracker = unihertz()
        tracker.tap(10_000L)
        tracker.tap(10_250L)
        assertTrue(tracker.toggleSelecting(11_000L))
        assertEquals(Mode.ON, tracker.mode)
        assertTrue(tracker.selecting)
        tracker.refresh(70_000L)
        assertTrue(tracker.selecting)
        tracker.refresh(71_100L)
        assertEquals(Mode.OFF, tracker.mode)
        assertFalse(tracker.selecting)
    }

    @Test
    fun `typing, Backspace, leaving the mode or the field end selecting`() {
        val field = LiveField("một hai", 3)
        for (code in listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_DEL)) {
            padArrow(right, field)
            down(shift, field); up(shift)
            // Ctrl alone keeps it: Ctrl + C comes next.
            assertFalse(down(KeyEvent.KEYCODE_CTRL_LEFT, field))
            assertTrue(CursorAssist.tracker.selecting)
            assertFalse("the key itself goes on, to replace or delete the selection", down(code, field))
            assertFalse(CursorAssist.tracker.selecting)
        }
        down(shift, field); up(shift)
        assertTrue(CursorAssist.tracker.selecting)
        CursorAssist.onFieldChanged()
        assertFalse(CursorAssist.tracker.selecting)

        val tracker = unihertz()
        tracker.onArrow(10_000L)
        tracker.toggleSelecting(10_500L)
        tracker.tap(11_000L)
        tracker.tap(11_250L)
        assertEquals(Mode.OFF, tracker.mode)
        assertFalse(tracker.selecting)
    }

    @Test
    fun `Shift held with a letter is given back first, so it still makes a capital`() {
        val field = LiveField("một", 1)
        padArrow(right, field)
        assertTrue(down(shift, field))
        assertFalse(down(KeyEvent.KEYCODE_A, field))
        assertEquals(listOf(shift), givenBack)
        assertFalse("its release is an ordinary one", up(shift))
        assertFalse(CursorAssist.tracker.selecting)
    }

    @Test
    fun `Shift is left alone outside cursor mode and while it has another use`() {
        val field = LiveField("một", 1)
        assertFalse(down(shift, field))
        assertFalse(up(shift))
        padArrow(right, field)
        assertFalse(down(shift, field, shiftSelects = false))
        assertFalse(up(shift))
        assertFalse(CursorAssist.tracker.selecting)
    }

    @Test
    fun `two quick presses of Shift are no double tap`() {
        val tracker = CursorModeTracker(CursorModeTracker.Source.PLEKTRA)
        tracker.onArrow(10_000L)
        for (t in listOf(11_000L, 11_250L)) {
            // Pressing Shift touches the pad first, as in the log of 26.12.26.
            tracker.onTouchDown(t, 0f, 360f)
            tracker.onModifierKey(t + 60L)
            tracker.toggleSelecting(t + 120L)
            tracker.onTouchUp(t + 150L, 0f, 360f, span)
        }
        assertEquals(Mode.ON, tracker.mode)
        assertFalse(tracker.selecting)
    }

    @Test
    fun `arrows from the real keys are not the Cursor assistant's`() {
        val field = Field("abc", 0)
        assertFalse(CursorAssist.handleKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, key(KeyEvent.KEYCODE_DPAD_LEFT), fromPad = false, ic = field, shiftHeld = false))
        assertEquals(Mode.OFF, CursorAssist.tracker.mode)
    }

    // ---- Telex after the cursor moved ----

    /**
     * Types [keys] with Telex after [before] (with [after] after the cursor), the way the keyboard
     * does, minding [fresh]; [retone]: the setting "edit the tone of the word at the cursor".
     */
    private fun type(before: String, keys: String, fresh: TelexFreshWord, after: String = "", retone: Boolean = false): String {
        var text = before
        for (key in keys) {
            val context = fresh.context(text, key, retone) { after }
            val rewrite = VietnameseTelexProcessor.rewrite(context, key)
            if (rewrite == null) {
                text += key
                fresh.onPlain(key)
            } else {
                text = text.dropLast(rewrite.replaceCount) + rewrite.replacement
                fresh.onRewrite(context, rewrite.replaceCount, rewrite.replacement)
            }
        }
        return text
    }

    @Test
    fun `after the cursor moved Telex does not build on the word before it`() {
        val fresh = TelexFreshWord()
        assertEquals("bán", type("ban", "s", fresh))
        fresh.onCursorMoved()
        assertEquals("bans", type("ban", "s", fresh))
        fresh.onCursorMoved()
        assertEquals("ban á", type("ban ", "as", fresh))
        fresh.onCursorMoved()
        assertEquals("banviệt", type("ban", "vieetj", fresh))
    }

    @Test
    fun `with the cursor right at the end of a word, a tone key edits that word`() {
        for (after in listOf("", " cong", ", ", ".")) {
            val fresh = TelexFreshWord()
            fresh.onCursorMoved()
            assertEquals("after '$after'", "bán", type("ban", "s", fresh, after, retone = true))
        }
        val fresh = TelexFreshWord()
        fresh.onCursorMoved()
        assertEquals("Việt", type("Viêt", "j", fresh, " Nam", retone = true))
        fresh.onCursorMoved()
        assertEquals("ban", type("bán", "z", fresh, "", retone = true))
    }

    @Test
    fun `a tone key starts a new word in the middle of a word, after a space, or with the setting off`() {
        val fresh = TelexFreshWord()
        fresh.onCursorMoved()
        assertEquals("bans", type("ban", "s", fresh, "g", retone = true)) // ba n|g
        fresh.onCursorMoved()
        assertEquals("ban s", type("ban ", "s", fresh, "", retone = true))
        fresh.onCursorMoved()
        assertEquals("bans", type("ban", "s", fresh, "", retone = false))
        // The field would not say what follows: a new word, to be safe.
        fresh.onCursorMoved()
        assertEquals("", fresh.context("ban", 's', true) { null })
    }

    @Test
    fun `only the first key after the cursor moved may edit the old word`() {
        val fresh = TelexFreshWord()
        fresh.onCursorMoved()
        // A letter first: a new word "a", then the tone goes on it.
        assertEquals("baná", type("ban", "as", fresh, "", retone = true))
    }

    @Test
    fun `backspace stays in the new word, then Telex reads the text as usual`() {
        val fresh = TelexFreshWord()
        fresh.onCursorMoved()
        type("ban", "a", fresh)
        fresh.onDelete()
        assertEquals("", fresh.word)
        fresh.onDelete()
        assertNull(fresh.word)
        assertEquals("bán", type("ban", "s", fresh))
    }

    @Test
    fun `space or punctuation ends the new word`() {
        val fresh = TelexFreshWord()
        fresh.onCursorMoved()
        type("ban", "a", fresh)
        fresh.onPlain(' ')
        assertNull(fresh.word)
        fresh.onCursorMoved()
        CursorAssist.telex.onCursorMoved()
        CursorAssist.handleKeyDown(KeyEvent.KEYCODE_COMMA, key(KeyEvent.KEYCODE_COMMA), fromPad = false, ic = null, shiftHeld = false)
        assertNull(CursorAssist.telex.word)
    }

    @Test
    fun `an arrow of the Cursor assistant starts a new word`() {
        CursorAssist.handleKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, key(KeyEvent.KEYCODE_DPAD_LEFT), fromPad = true, ic = null, shiftHeld = false)
        assertEquals("", CursorAssist.telex.word)
    }
}
