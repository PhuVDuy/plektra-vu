package rocks.pkb.plektra.cursor

import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import kotlin.math.max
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
import rocks.pkb.plektra.cursor.CursorModeTracker.Source

/**
 * F2: Plektra moves the cursor itself. The logs recorded on the Titan 2 (test/resources/cursor, copied
 * from notes/cursor-test) are played back through [CursorAssist] into a model of a text field.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CursorOwnModeTest {

    private val span = 1440f

    /** Uptime never goes back, and [CursorAssist] remembers the last key: each test starts later. */
    private val base = nextBase.also { nextBase += 10_000_000L }
    private var now = base + 50_000L

    private companion object {
        var nextBase = 1_000_000L
    }

    @Before
    fun setUp() {
        CursorAssist.onFieldChanged()
        CursorAssist.useSource(Source.PLEKTRA)
    }

    @After
    fun tearDown() {
        CursorAssist.onFieldChanged()
        CursorAssist.useSource(Source.PLEKTRA)
    }

    /**
     * A field of several lines that handles arrows as Android's ArrowKeyMovementMethod does. An arrow
     * without Shift at the very start or end takes the focus out of a real field: [escaped] counts it.
     */
    private class TextField(text: String, cursor: Int) {
        val text = SpannableStringBuilder(text).also { Selection.setSelection(it, cursor) }
        val arrows = mutableListOf<Int>()
        var escaped = 0
        private var shiftDown = false
        val ic = object : BaseInputConnection(View(ApplicationProvider.getApplicationContext()), true) {
            override fun getEditable(): Editable = this@TextField.text
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                onKey(event)
                return true
            }
        }
        val anchor get() = Selection.getSelectionStart(text)
        val cursor get() = Selection.getSelectionEnd(text)
        val selected get() = text.substring(minOf(anchor, cursor), maxOf(anchor, cursor))
        val line get() = text.substring(0, cursor).count { it == '\n' }

        private fun onKey(event: KeyEvent) {
            val down = event.action == KeyEvent.ACTION_DOWN
            if (event.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT) shiftDown = down
            if (!down || !CursorArrowPolicy.isArrow(event.keyCode)) return
            assertEquals("Shift is on the arrow as well", shiftDown, event.isShiftPressed)
            arrows += event.keyCode
            val to = target(event.keyCode)
            when {
                shiftDown -> Selection.extendSelection(text, to)
                anchor != cursor -> Selection.setSelection(
                    text, if (CursorArrowPolicy.goesBack(event.keyCode)) minOf(anchor, cursor) else maxOf(anchor, cursor),
                )
                to == cursor -> escaped++
                else -> Selection.setSelection(text, to)
            }
        }

        private fun target(code: Int): Int {
            val at = cursor
            val lineStart = text.lastIndexOf('\n', at - 1) + 1
            val lineEnd = text.indexOf('\n', at).let { if (it < 0) text.length else it }
            return when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> max(0, at - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> minOf(text.length, at + 1)
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (lineStart == 0) return 0
                    val above = text.lastIndexOf('\n', lineStart - 2) + 1
                    minOf(above + at - lineStart, lineStart - 1)
                }
                else -> {
                    if (lineEnd == text.length) return text.length
                    val belowEnd = text.indexOf('\n', lineEnd + 1).let { if (it < 0) text.length else it }
                    minOf(lineEnd + 1 + at - lineStart, belowEnd)
                }
            }
        }
    }

    /** [lines] lines of 99 characters, the cursor in the middle of line [at]. */
    private fun bigField(lines: Int = 21, at: Int = 10) =
        TextField(List(lines) { "x".repeat(99) }.joinToString("\n"), at * 100 + 50)

    // ---- Playing back a log ----

    /** What one touch of the log did. */
    private data class Touch(
        val upAt: Long, val dx: Int, val dy: Int, val arrows: List<Int>, val taken: Boolean,
        val modeBefore: Mode, val modeAfter: Mode, val selecting: Boolean, val line: Int, val cursor: Int, val selected: Int,
    ) {
        val isSwipe get() = max(abs(dx), abs(dy)) > 150
        val sideways get() = abs(dx) > abs(dy)
    }

    private class Played(val touches: List<Touch>, val modes: List<Pair<Long, Mode>>, val keysThrough: List<Int>) {
        val swipes get() = touches.filter { it.isSwipe }
    }

    private val downLine = Regex("""\+(\d+) ms\s+chạm XUỐNG x=(-?\d+) y=(-?\d+).*""")
    private val upLine = Regex("""\+(\d+) ms\s+chạm NHẤC sau (\d+) ms, dx=(-?\d+) dy=(-?\d+) \((\d+) lần di\).*""")
    private val keyLine = Regex("""\+(\d+) ms\s+IME phím (DOWN|UP) \w+\((\d+)\) scan=\d+ dev=(\d+)'.*?meta=0x([0-9a-f]+)(?: lặp=(\d+))?.*""")

    /**
     * Plays [name] into [field]. The log has the start, the lift and the number of moves of a touch;
     * the moves are put evenly on the straight line between them.
     */
    private fun play(name: String, field: TextField): Played {
        val events = mutableListOf<Pair<Long, () -> Unit>>()
        val touches = mutableListOf<Touch>()
        val modes = mutableListOf<Pair<Long, Mode>>()
        val through = mutableListOf<Int>()
        var downX = 0f
        var downY = 0f
        fun touch(action: Int, x: Float, y: Float, at: Long) =
            CursorAssist.handleTouch(action, x, y, span, base + at) { field.ic }
        // In the order of the log: a key's last repeat can carry a later time than its release.
        var order = 0L
        val lines = javaClass.classLoader!!.getResourceAsStream("cursor/$name")!!.bufferedReader().readLines()
        for (line in lines) {
            downLine.matchEntire(line)?.let { m ->
                val (t, x, y) = m.destructured
                downX = x.toFloat(); downY = y.toFloat()
                val (sx, sy) = downX to downY
                order = max(order, t.toLong())
                events += order to { touch(MotionEvent.ACTION_DOWN, sx, sy, t.toLong()) }
            }
            upLine.matchEntire(line)?.let { m ->
                val t = m.groupValues[1].toLong()
                val (ms, dx, dy, moves) = m.groupValues.drop(2).map { it.toInt() }
                val (sx, sy) = downX to downY
                var sentBefore = 0
                var modeBefore = Mode.OFF
                events += (t - ms) to { sentBefore = field.arrows.size; modeBefore = CursorAssist.tracker.mode }
                for (i in 1..moves) {
                    val at = t - ms + ms.toLong() * i / moves
                    events += at to { touch(MotionEvent.ACTION_MOVE, sx + dx * i / moves, sy + dy * i / moves, at) }
                }
                order = max(order, t)
                events += order to {
                    val taken = touch(MotionEvent.ACTION_UP, sx + dx, sy + dy, t)
                    val tracker = CursorAssist.tracker
                    touches += Touch(
                        t, dx, dy, field.arrows.drop(sentBefore), taken, modeBefore, tracker.mode,
                        tracker.selecting, field.line, field.cursor, field.selected.length,
                    )
                }
            }
            keyLine.matchEntire(line)?.let { m ->
                val t = m.groupValues[1].toLong()
                val down = m.groupValues[2] == "DOWN"
                val code = m.groupValues[3].toInt()
                val meta = m.groupValues[5].toInt(16)
                val repeat = m.groupValues[6].toIntOrNull() ?: 0
                order = max(order, t)
                events += order to {
                    val at = base + t
                    if (down) {
                        val event = KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, repeat, meta)
                        val taken = CursorAssist.handleKeyDown(
                            code, event, fromPad = m.groupValues[4] == "8", ic = field.ic, shiftHeld = false,
                        )
                        if (!taken) through += code
                    } else {
                        CursorAssist.onKeyUp(code, at)
                    }
                }
            }
        }
        var mode = CursorAssist.tracker.mode
        for ((t, run) in events.sortedBy { it.first }) {
            run()
            if (CursorAssist.tracker.mode != mode) {
                mode = CursorAssist.tracker.mode
                modes += t to mode
            }
        }
        return Played(touches, modes, through)
    }

    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP
    private val down = KeyEvent.KEYCODE_DPAD_DOWN

    /** Every swipe moved only its own way, and made no gesture of Plektra's. */
    private fun assertStraight(swipes: List<Touch>) {
        for (swipe in swipes) {
            val expected = if (swipe.sideways) (if (swipe.dx > 0) right else left) else (if (swipe.dy > 0) down else up)
            assertTrue("$swipe moved nothing", swipe.arrows.isNotEmpty())
            assertEquals("$swipe", setOf(expected), swipe.arrows.toSet())
            assertTrue("$swipe is the cursor's", swipe.taken)
        }
    }

    @Test
    fun `log with the Cursor assistant off - right, left, up and down move the cursor that way`() {
        val field = bigField()
        val played = play("tat-cursor-assistant-log-26.12.27.txt", field)
        assertEquals(listOf(3317L to Mode.ON), played.modes)
        assertEquals(4, played.swipes.size)
        assertStraight(played.swipes)
        assertEquals(listOf(right, left, up, down), played.swipes.map { it.arrows.first() })
        val (r, l, u, d) = played.swipes
        assertEquals("sideways stays on the line", listOf(10, 10), listOf(r.line, l.line))
        // 725 px in 246 ms and 662 px up: about as Unihertz (12 characters, 5 lines) or, quick, up to twice.
        assertTrue("${r.arrows.size}", r.arrows.size in 12..25)
        assertTrue("${u.arrows.size}", u.arrows.size in 4..5)
        assertTrue("${d.arrows.size}", d.arrows.size in 4..6)
        assertTrue("404 is swallowed, it would delete a word", played.keysThrough.isEmpty())
    }

    @Test
    fun `log of 26_12_27 - after Shift every swipe selects and none ends selecting`() {
        val field = bigField()
        val anchor = field.anchor
        val played = play("shift-toggle-log-26.12.27.txt", field)
        assertEquals(listOf(2489L to Mode.ON), played.modes)
        assertEquals(7, played.swipes.size)
        assertStraight(played.swipes)
        assertTrue(played.swipes.all { it.selecting && it.modeAfter == Mode.ON })
        assertEquals("the anchor stays", anchor, field.anchor)
        // Five swipes right open the selection, two left close some of it again.
        val lengths = played.swipes.map { it.selected }
        assertEquals(lengths.take(5).sorted().distinct(), lengths.take(5))
        assertTrue("$lengths", lengths[5] < lengths[4] && lengths[6] < lengths[5])
        assertTrue(played.keysThrough.isEmpty())
    }

    @Test
    fun `log of the morning - slanted swipes stay on their line, a short and a long Shift both toggle`() {
        val field = bigField()
        val played = play("log-26.12.27-sang-23-12.txt", field)
        // Double tap: on, off, on; nothing else.
        assertEquals(listOf(1032L to Mode.ON, 9083L to Mode.OFF, 18314L to Mode.ON), played.modes)
        assertEquals(7, played.swipes.size)
        assertStraight(played.swipes.take(4))
        assertTrue("short Shift: the first four select", played.swipes.take(4).all { it.selecting })
        assertTrue("sideways only", played.swipes.all { it.line == 10 })
        // The second double tap left the mode, so the log's next three swipes are Plektra's again.
        assertTrue(played.swipes.drop(4).all { it.arrows.isEmpty() && !it.taken })
        assertTrue("Shift held 1.8 s", CursorAssist.tracker.selecting)
    }

    @Test
    fun `log of the morning - the three swipes without Shift move the cursor on its line`() {
        // As the user meant them: the mode was off before that double tap.
        val field = bigField()
        CursorAssist.tracker.onArrow(base) // the playback starts inside the mode; its first double tap leaves it
        val played = play("log-26.12.27-sang-23-12.txt", field)
        val swipes = played.swipes.drop(4)
        assertStraight(swipes)
        assertEquals(listOf(left, right, left), swipes.map { it.arrows.first() })
        assertTrue(swipes.all { !it.selecting && it.selected == 0 && it.line == 10 })
    }

    @Test
    fun `log of a held Shift - it turns selecting on when it is released`() {
        val played = play("shift-hold-log-26.12.26.txt", bigField())
        assertEquals(1, played.modes.size)
        assertTrue(CursorAssist.tracker.selecting)
        assertEquals(emptyList<Int>(), played.keysThrough)
    }

    @Test
    fun `log of F0 with the Cursor assistant on - its arrows are dropped, typing ends the mode and never starts it`() {
        val field = bigField(lines = 60, at = 45)
        val played = play("f0-log-26.12.24.txt", field)
        assertEquals(
            listOf(
                17_048L to Mode.ON, 36_589L to Mode.OFF, // A
                55_933L to Mode.ON, 72_688L to Mode.OFF, // B, ended by typing E
                79_191L to Mode.ON, 81_186L to Mode.OFF, // "oo" before it turned nothing on
                96_722L to Mode.ON, 103_360L to Mode.OFF, // D, after typing "xin cha"
                119_797L to Mode.ON, 126_802L to Mode.OFF, // E1, taps that slid 64 px
                139_482L to Mode.ON, 146_623L to Mode.OFF, // E2, a tap that slid 97 px
            ),
            played.modes,
        )
        assertStraight(played.swipes.filter { it.modeBefore == Mode.ON })
        assertTrue("no arrow of Unihertz's reaches the field", played.keysThrough.none { CursorArrowPolicy.isArrow(it) })
        assertEquals(0, field.escaped)
        // The keys typed all go on as usual.
        assertTrue(played.keysThrough.containsAll(listOf(KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_Q)))
    }

    // ---- The swipe ----

    private fun arrowsOf(swiper: CursorSwiper, points: List<Triple<Long, Float, Float>>): Map<Int, Int> {
        val (t0, x0, y0) = points.first()
        swiper.onDown(t0, x0, y0, span)
        return points.drop(1).mapNotNull { (t, x, y) -> swiper.onMove(t, x, y) }
            .groupBy({ it.keyCode }, { it.count }).mapValues { it.value.sum() }
    }

    private fun line(dx: Float, dy: Float, ms: Long): List<Triple<Long, Float, Float>> {
        val n = (ms / 20).toInt()
        return (0..n).map { Triple(1_000L + it * 20L, 700f + dx * it / n, 900f + dy * it / n) }
    }

    @Test
    fun `the direction is locked from the start of the swipe, whatever comes after`() {
        // Sideways first, then more down than sideways.
        val bent = line(200f, 40f, 200) + line(260f, 600f, 300).map { Triple(it.first + 200, it.second + 200, it.third + 40) }
        assertEquals(setOf(right), arrowsOf(CursorSwiper(), bent).keys)
        // Up first, then sideways.
        val hook = line(20f, -200f, 200) + line(500f, -40f, 300).map { Triple(it.first + 200, it.second + 20, it.third - 200) }
        assertEquals(setOf(up), arrowsOf(CursorSwiper(), hook).keys)
        // The most slanted sideways swipes in the logs: 42 %; even 60 % stays sideways.
        for (slant in listOf(0.18f, 0.42f, 0.6f)) {
            assertEquals(setOf(left), arrowsOf(CursorSwiper(), line(-800f, 800f * slant, 400)).keys)
        }
    }

    @Test
    fun `a quick swipe goes further than a slow one, sensitivity scales both, turning back comes back`() {
        val slow = arrowsOf(CursorSwiper(), line(610f, 0f, 900)).getValue(right)
        val quick = arrowsOf(CursorSwiper(), line(610f, 0f, 200)).getValue(right)
        assertEquals(10, slow)
        assertTrue("$quick", quick in 14..20)
        val twice = CursorSwiper().apply { sensitivity = 2f }
        assertEquals(20, arrowsOf(twice, line(610f, 0f, 900)).getValue(right))
        val half = CursorSwiper().apply { sensitivity = 0.5f }
        assertEquals(5, arrowsOf(half, line(610f, 0f, 900)).getValue(right))
        val back = line(400f, 0f, 600) + line(-400f, 0f, 600).map { Triple(it.first + 600, it.second + 400, it.third) }
        val both = arrowsOf(CursorSwiper(), back)
        assertTrue("$both", abs(both.getValue(right) - both.getValue(left)) <= 1)
    }

    @Test
    fun `a tap or a resting finger moves nothing`() {
        assertTrue(arrowsOf(CursorSwiper(), line(60f, -50f, 100)).isEmpty())
        assertTrue(arrowsOf(CursorSwiper().apply { sensitivity = 2f }, line(-70f, 0f, 300)).isEmpty())
    }

    // ---- The mode ----

    private fun swipe(field: TextField, dx: Float, dy: Float, ms: Long = 400): Boolean {
        now += 500
        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 700f, 900f, span, now) { field.ic }
        val n = (ms / 20).toInt()
        for (i in 1..n) {
            now += 20
            CursorAssist.handleTouch(MotionEvent.ACTION_MOVE, 700f + dx * i / n, 900f + dy * i / n, span, now) { field.ic }
        }
        return CursorAssist.handleTouch(MotionEvent.ACTION_UP, 700f + dx, 900f + dy, span, now) { field.ic }
    }

    private fun doubleTap(field: TextField?, x: Float = 700f, apart: Float = 0f) {
        for (tapX in listOf(x, x + apart)) {
            CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, tapX, 900f, span, now) { field?.ic }
            now += 80
            CursorAssist.handleTouch(MotionEvent.ACTION_UP, tapX, 900f, span, now) { field?.ic }
            now += 100
        }
    }

    private fun press(code: Int, field: TextField, ctrl: Boolean = false, holdMs: Long = 60) {
        CursorAssist.handleKeyDown(
            code, KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0), fromPad = false, ic = field.ic,
            shiftHeld = false, ctrlActive = ctrl,
        )
        now += holdMs
        CursorAssist.onKeyUp(code, now)
    }

    private val mode get() = CursorAssist.tracker.mode

    @Test
    fun `a double tap within 700 ms of typing is ignored, later it counts`() {
        val field = bigField()
        press(KeyEvent.KEYCODE_A, field)
        now += 200
        doubleTap(field)
        assertEquals(Mode.OFF, mode)
        now += 1_000
        press(KeyEvent.KEYCODE_A, field, holdMs = 2_000)
        now += 600 // counted from the release, not only the press
        doubleTap(field)
        assertEquals(Mode.OFF, mode)
        now += 1_000
        press(KeyEvent.KEYCODE_A, field)
        now += 710
        doubleTap(field)
        assertEquals(Mode.ON, mode)
    }

    @Test
    fun `a key between two taps, or taps far apart, are no double tap`() {
        val field = bigField()
        now += 5_000
        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 700f, 900f, span, now) { field.ic }
        CursorAssist.handleTouch(MotionEvent.ACTION_UP, 700f, 900f, span, now + 60) { field.ic }
        now += 80
        press(KeyEvent.KEYCODE_A, field, holdMs = 20)
        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 700f, 900f, span, now + 70) { field.ic }
        CursorAssist.handleTouch(MotionEvent.ACTION_UP, 700f, 900f, span, now + 130) { field.ic }
        assertEquals(Mode.OFF, mode)
        now += 5_000
        doubleTap(field, x = 300f, apart = 600f)
        assertEquals(Mode.OFF, mode)
    }

    @Test
    fun `typing ends the mode, Backspace, Ctrl plus a key and modifiers do not`() {
        val field = bigField()
        for (code in listOf(KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_COMMA)) {
            now += 2_000
            doubleTap(field)
            assertEquals(Mode.ON, mode)
            press(KeyEvent.KEYCODE_DEL, field)
            press(KeyEvent.KEYCODE_ALT_LEFT, field)
            press(KeyEvent.KEYCODE_C, field, ctrl = true)
            assertEquals(Mode.ON, mode)
            press(code, field)
            assertEquals(Mode.OFF, mode)
        }
        field.arrows.clear()
        now += 1_000
        assertFalse("a swipe up picks the suggestion again", swipe(field, 0f, -600f))
        assertTrue(field.arrows.isEmpty())
    }

    @Test
    fun `a key pressed during a swipe stops it, and the rest of it is still no gesture`() {
        val field = bigField()
        now += 2_000
        doubleTap(field)
        now += 400
        fun touch(action: Int, y: Float) = CursorAssist.handleTouch(action, 700f, y, span, now) { field.ic }
        touch(MotionEvent.ACTION_DOWN, 1200f)
        now += 20
        touch(MotionEvent.ACTION_MOVE, 1000f)
        val sent = field.arrows.size
        press(KeyEvent.KEYCODE_A, field)
        assertTrue(touch(MotionEvent.ACTION_MOVE, 600f))
        assertTrue(touch(MotionEvent.ACTION_UP, 500f))
        assertEquals(sent, field.arrows.size)
    }

    @Test
    fun `Shift again keeps the selection and the mode, and the next swipe moves the cursor`() {
        val field = bigField()
        now += 2_000
        doubleTap(field)
        press(KeyEvent.KEYCODE_SHIFT_LEFT, field)
        swipe(field, 300f, 0f)
        val selected = field.selected
        assertTrue(selected.isNotEmpty())
        press(KeyEvent.KEYCODE_SHIFT_LEFT, field, holdMs = 1_800)
        assertEquals(Mode.ON, mode)
        assertFalse(CursorAssist.tracker.selecting)
        assertEquals(selected, field.selected)
        swipe(field, 300f, 0f)
        assertEquals("", field.selected)
        press(KeyEvent.KEYCODE_SHIFT_LEFT, field)
        swipe(field, 0f, 500f)
        assertTrue("selects by lines too", field.selected.count { it == '\n' } >= 2)
    }

    @Test
    fun `the cursor never leaves the field`() {
        // An emoji is two units but one step; the arrows must be counted in steps.
        val field = TextField("ab\ncd", 3)
        now += 2_000
        doubleTap(field)
        for ((dx, dy) in listOf(900f to 0f, 0f to 700f, -1000f to 0f, 0f to -700f, 0f to 700f, 900f to 0f)) {
            swipe(field, dx, dy, ms = 200)
            assertEquals("after $dx, $dy", 0, field.escaped)
        }
        assertEquals("the last ones reached the end", field.text.length, field.cursor)
    }

    @Test
    fun `an emoji counts as one step to the end of the text`() {
        val field = TextField("a😀e\u0301b", 0)
        val sent = mutableListOf<Int>()
        val ic = object : BaseInputConnection(View(ApplicationProvider.getApplicationContext()), true) {
            override fun getEditable(): Editable = field.text
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) sent += event.keyCode
                return true
            }
        }
        now += 2_000
        doubleTap(field)
        now += 500
        CursorAssist.handleTouch(MotionEvent.ACTION_DOWN, 100f, 900f, span, now) { ic }
        // The field does not even report its cursor moving: a slow app.
        for (i in 1..20) CursorAssist.handleTouch(MotionEvent.ACTION_MOVE, 100f + 60f * i, 900f, span, now + 20L * i) { ic }
        assertEquals("a, the emoji, e with its accent, b", 4, sent.size)
    }

    @Test
    fun `without a text field there is no mode`() {
        now += 2_000
        doubleTap(null)
        assertEquals(Mode.OFF, mode)
    }

    @Test
    fun `the mode ends by itself after the chosen time without a move`() {
        val field = bigField()
        now += 2_000
        doubleTap(field)
        val tracker = CursorAssist.tracker
        now += 20_000
        swipe(field, 300f, 0f)
        tracker.refresh(now + tracker.onTimeoutMs - 1_000)
        assertEquals(Mode.ON, mode)
        tracker.refresh(now + tracker.onTimeoutMs + 100)
        assertEquals(Mode.OFF, mode)
    }

    @Test
    fun `Telex starts a new word where the cursor went`() {
        val field = bigField()
        now += 2_000
        doubleTap(field)
        assertNull(CursorAssist.telex.word)
        swipe(field, 300f, 0f)
        assertEquals("", CursorAssist.telex.word)
    }
}
