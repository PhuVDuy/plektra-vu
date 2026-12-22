package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import rocks.pkb.plektra.stickers.StickerStripModel.KeyAction

/** E3 (rows, pages, fixed keys) and E4 (swiping on the touch keyboard turns the page). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StickerRowsAndSwipeTest {

    private val down = MotionEvent.ACTION_DOWN
    private val move = MotionEvent.ACTION_MOVE
    private val up = MotionEvent.ACTION_UP

    @After
    fun tearDown() {
        StickerKeyboard.isOpen = false
        StickerKeyboard.isPicking = false
        StickerKeyboard.swipeOnlyWhilePicking = false
        StickerKeyboard.keyHandler = null
        StickerKeyboard.lastKeyTimeMs = 0L
        StickerKeyboard.canShowForTest = null
        StickerKeyboard.openedForPicking = false
    }

    // ---- Build 5: the picking shortcut goes back to how the strip was ----

    @Test
    fun `the picking shortcut pressed again closes the strip it opened`() {
        StickerKeyboard.canShowForTest = true
        assertTrue(StickerKeyboard.togglePicking())
        assertTrue(StickerKeyboard.isOpen)
        assertTrue(StickerKeyboard.isPicking)
        assertTrue(StickerKeyboard.togglePicking())
        assertFalse(StickerKeyboard.isPicking)
        assertFalse(StickerKeyboard.isOpen)
    }

    @Test
    fun `the picking shortcut pressed again leaves open a strip that was open before`() {
        StickerKeyboard.canShowForTest = true
        assertTrue(StickerKeyboard.open())
        StickerKeyboard.togglePicking()
        assertTrue(StickerKeyboard.isPicking)
        StickerKeyboard.togglePicking()
        assertFalse(StickerKeyboard.isPicking)
        assertTrue(StickerKeyboard.isOpen)
    }

    @Test
    fun `Enter or Back stop picking and leave the strip open, even when the shortcut opened it`() {
        StickerKeyboard.canShowForTest = true
        StickerKeyboard.togglePicking()
        StickerKeyboard.stopPicking() // what Enter, Back and Esc do
        assertFalse(StickerKeyboard.isPicking)
        assertTrue(StickerKeyboard.isOpen)
        // The strip is open now: the shortcut starts picking, and pressed again only stops it.
        StickerKeyboard.togglePicking()
        StickerKeyboard.togglePicking()
        assertFalse(StickerKeyboard.isPicking)
        assertTrue(StickerKeyboard.isOpen)
        assertEquals(KeyAction.Leave, StickerStripModel.keyAction(KeyEvent.KEYCODE_ENTER, false))
        assertEquals(KeyAction.Leave, StickerStripModel.keyAction(KeyEvent.KEYCODE_BACK, false))
    }

    @Test
    fun `no bar to show the strip, no picking`() {
        StickerKeyboard.canShowForTest = false
        assertFalse(StickerKeyboard.togglePicking())
        assertFalse(StickerKeyboard.isPicking)
        assertFalse(StickerKeyboard.isOpen)
    }

    // ---- Rows and pages ----

    @Test
    fun `rows go 1, 2, 3, 1 and are remembered with the swipe setting`() {
        var catalog = StickerCatalog()
        assertEquals(1, catalog.stripRows)
        assertFalse(catalog.swipeOnlyWhilePicking)
        catalog = catalog.withNextStripRows()
        assertEquals(2, catalog.stripRows)
        catalog = catalog.withNextStripRows()
        assertEquals(3, catalog.stripRows)
        assertEquals(1, catalog.withNextStripRows().stripRows)
        val saved = StickerCatalog.fromJson(catalog.copy(swipeOnlyWhilePicking = true).toJson())
        assertEquals(3, saved.stripRows)
        assertTrue(saved.swipeOnlyWhilePicking)
    }

    @Test
    fun `the first ten stickers are Q to P on the first page with 1, 2 or 3 rows`() {
        for (rows in 1..3) {
            for (slot in 0 until 10) assertEquals(slot, StickerStripModel.positionOf(slot, rows, page = 0))
        }
        assertEquals("QWERTYUIOP", (0 until 10).joinToString("") { StickerStripModel.slotLabel(0, it)!! })
    }

    @Test
    fun `stickers go along each row then the next row then the next page`() {
        // 1 row: page 2 is stickers 11–20 on Q…P.
        assertEquals(10, StickerStripModel.positionOf(0, rows = 1, page = 1))
        assertEquals(19, StickerStripModel.positionOf(9, rows = 1, page = 1))
        // 2 rows (10 + 9): A is sticker 11 on page 1; page 2 starts at sticker 20.
        assertEquals(10, StickerStripModel.positionOf(StickerStripModel.slotOf(1, 0), rows = 2, page = 0))
        assertEquals(19, StickerStripModel.positionOf(0, rows = 2, page = 1))
        // 3 rows (10 + 9 + 7): X (row 3, column 2) on page 2 is sticker 26 + 20 + 1 = 47.
        assertEquals(20, StickerStripModel.slotOf(2, 1))
        assertEquals(46, StickerStripModel.positionOf(StickerStripModel.slotOf(2, 1), rows = 3, page = 1))
        assertEquals(1, StickerStripModel.pageCount(0, 1))
        assertEquals(1, StickerStripModel.pageCount(10, 1))
        assertEquals(2, StickerStripModel.pageCount(11, 1))
        assertEquals(1, StickerStripModel.pageCount(19, 2))
        assertEquals(2, StickerStripModel.pageCount(20, 2))
        assertEquals(2, StickerStripModel.pageCount(52, 3))
        assertEquals(3, StickerStripModel.pageCount(53, 3))
        assertEquals(1, StickerStripModel.pageOf(10, 1))
        assertEquals(0, StickerStripModel.pageOf(18, 2))
        assertEquals(1, StickerStripModel.pageOf(19, 2))
        assertEquals(1, StickerStripModel.pageOf(51, 3))
        assertEquals(2, StickerStripModel.pageOf(52, 3))
    }

    @Test
    fun `rows 2 and 3 hold only as many stickers as their keys, so every sticker shown has a key`() {
        assertEquals(listOf(10, 19, 26), (1..3).map(StickerStripModel::pageSize))
        assertEquals(listOf(10, 9, 7), (0..2).map(StickerStripModel::rowLength))
        for (rows in 1..3) {
            for (slot in 0 until StickerStripModel.pageSize(rows)) {
                val (row, column) = StickerStripModel.rowAndColumn(slot)!!
                assertEquals(slot, StickerStripModel.slotOf(row, column))
                assertNotNull("slot $slot has no key", StickerStripModel.slotLabel(row, column))
            }
        }
        assertEquals("ASDFGHJKL", (0 until 9).joinToString("") { StickerStripModel.slotLabel(1, it)!! })
        assertEquals("ZXCVBNM", (0 until 7).joinToString("") { StickerStripModel.slotLabel(2, it)!! })
        assertEquals(1 to 0, StickerStripModel.rowAndColumn(10))
        assertEquals(2 to 6, StickerStripModel.rowAndColumn(25))
        assertNull(StickerStripModel.rowAndColumn(26))
        assertNull(StickerStripModel.slotLabel(1, 9))
        assertNull(StickerStripModel.slotLabel(2, 7))
    }

    @Test
    fun `each row of keys sends its row of stickers`() {
        assertEquals(KeyAction.Send(0), StickerStripModel.keyAction(KeyEvent.KEYCODE_Q, false, rows = 3))
        assertEquals(KeyAction.Send(10), StickerStripModel.keyAction(KeyEvent.KEYCODE_A, false, rows = 3))
        assertEquals(KeyAction.Send(18), StickerStripModel.keyAction(KeyEvent.KEYCODE_L, false, rows = 3))
        assertEquals(KeyAction.Send(19), StickerStripModel.keyAction(KeyEvent.KEYCODE_Z, false, rows = 3))
        assertEquals(KeyAction.Send(25), StickerStripModel.keyAction(KeyEvent.KEYCODE_M, false, rows = 3))
        assertEquals(KeyAction.OpenCard(20), StickerStripModel.keyAction(KeyEvent.KEYCODE_X, false, shift = true, rows = 3))
        // Rows not shown: the letters type as before.
        assertEquals(KeyAction.Send(12), StickerStripModel.keyAction(KeyEvent.KEYCODE_D, false, rows = 2))
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_Z, false, rows = 2))
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_A, false, rows = 1))
        assertEquals(KeyAction.CycleRows, StickerStripModel.keyAction(KeyEvent.KEYCODE_SPACE, false, shift = true))
    }

    // ---- Swipes ----

    /** A swipe from ([x0], [y0]) to ([x1], [y1]) on a pad 1000 wide, starting at [t0], lasting [ms]. */
    private fun StickerSwipe.swipe(x0: Float, y0: Float, x1: Float, y1: Float, t0: Long = 10_000L, ms: Long = 300L, lastKey: Long = 0L): Int {
        assertEquals(0, onMotion(down, x0, y0, 1000f, t0, lastKey))
        assertEquals(0, onMotion(move, (x0 + x1) / 2, (y0 + y1) / 2, 1000f, t0 + ms / 2, lastKey))
        assertEquals(0, onMotion(move, x1, y1, 1000f, t0 + ms, lastKey))
        return onMotion(up, x1, y1, 1000f, t0 + ms + 5, lastKey)
    }

    @Test
    fun `a long sideways swipe turns the page, finger left for the next one`() {
        val swipe = StickerSwipe()
        assertEquals(+1, swipe.swipe(800f, 200f, 400f, 220f))
        assertEquals(-1, swipe.swipe(200f, 200f, 600f, 180f))
    }

    @Test
    fun `swipes up, down or slanted are not the strip's`() {
        val swipe = StickerSwipe()
        assertEquals(0, swipe.swipe(500f, 500f, 520f, 100f)) // up, to pick a suggestion
        assertEquals(0, swipe.swipe(500f, 100f, 480f, 500f)) // down
        assertEquals(0, swipe.swipe(800f, 400f, 450f, 200f)) // slanted: 350 across, 200 up
    }

    @Test
    fun `a short swipe does not turn the page unless it is quick`() {
        val swipe = StickerSwipe()
        assertEquals(0, swipe.swipe(500f, 200f, 400f, 200f, ms = 300L)) // 10 %, slow
        assertEquals(0, swipe.swipe(500f, 200f, 300f, 200f, ms = 400L)) // 20 %, slow
        assertEquals(+1, swipe.swipe(500f, 200f, 300f, 200f, ms = 60L)) // 20 % in 60 ms: a flick
        assertEquals(0, swipe.swipe(500f, 200f, 420f, 200f, ms = 20L)) // 8 %: too short even quick
    }

    @Test
    fun `a swipe right after typing is ignored`() {
        val swipe = StickerSwipe()
        // Key 300 ms before the touch: a finger resting while typing.
        assertEquals(0, swipe.swipe(800f, 200f, 400f, 200f, t0 = 10_000L, lastKey = 9_700L))
        // Key 600 ms before: a real swipe.
        assertEquals(+1, swipe.swipe(800f, 200f, 400f, 200f, t0 = 10_000L, lastKey = 9_400L))
        // A key pressed during the swipe.
        assertEquals(0, swipe.swipe(800f, 200f, 400f, 200f, t0 = 10_000L, lastKey = 10_100L))
        assertEquals(500L, StickerSwipe.TYPING_GUARD_MS)
    }

    @Test
    fun `a move with no touch before it starts the swipe there`() {
        val swipe = StickerSwipe()
        assertEquals(0, swipe.onMotion(move, 800f, 200f, 1000f, 10_000L, 0L))
        assertEquals(0, swipe.onMotion(move, 400f, 200f, 1000f, 10_300L, 0L))
        assertEquals(+1, swipe.onMotion(up, 400f, 200f, 1000f, 10_305L, 0L))
        assertEquals(0, swipe.onMotion(up, 400f, 200f, 1000f, 10_400L, 0L)) // a lift with no touch
    }

    // ---- Through StickerKeyboard ----

    /** Feeds a swipe to the keyboard; returns what each event returned. */
    private fun keyboardSwipe(x0: Float, y0: Float, x1: Float, y1: Float, t0: Long = 10_000L): List<Boolean> = listOf(
        StickerKeyboard.onTrackpadMotion(down, x0, y0, 1000f, t0),
        StickerKeyboard.onTrackpadMotion(move, x1, y1, 1000f, t0 + 300),
        StickerKeyboard.onTrackpadMotion(up, x1, y1, 1000f, t0 + 305),
    )

    @Test
    fun `with the strip open only the lift of a sideways swipe is taken`() {
        StickerKeyboard.isOpen = true
        assertEquals(listOf(false, false, true), keyboardSwipe(800f, 200f, 400f, 200f))
        // Swipe up: nothing taken, so the suggestion gesture still sees the whole swipe.
        assertEquals(listOf(false, false, false), keyboardSwipe(500f, 500f, 510f, 100f))
        // A short swipe: nothing taken, nothing happens.
        assertEquals(listOf(false, false, false), keyboardSwipe(500f, 200f, 420f, 200f))
    }

    @Test
    fun `with the strip closed no swipe is taken`() {
        StickerKeyboard.isOpen = false
        assertEquals(listOf(false, false, false), keyboardSwipe(800f, 200f, 400f, 200f))
    }

    @Test
    fun `a swipe just after a key press is not taken`() {
        StickerKeyboard.isOpen = true
        val key = KeyEvent(9_800L, 9_800L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0)
        assertFalse(StickerKeyboard.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_A, key, modifierHeld = false))
        assertEquals(9_800L, StickerKeyboard.lastKeyTimeMs)
        assertEquals(listOf(false, false, false), keyboardSwipe(800f, 200f, 400f, 200f, t0 = 10_000L))
        assertEquals(listOf(false, false, true), keyboardSwipe(800f, 200f, 400f, 200f, t0 = 10_400L))
    }

    @Test
    fun `the setting keeps keyboard swipes for picking only`() {
        StickerKeyboard.isOpen = true
        StickerKeyboard.swipeOnlyWhilePicking = true
        StickerKeyboard.isPicking = false
        assertEquals(listOf(false, false, false), keyboardSwipe(800f, 200f, 400f, 200f))
        StickerKeyboard.isPicking = true
        assertEquals(listOf(false, false, true), keyboardSwipe(800f, 200f, 400f, 200f))
        StickerKeyboard.swipeOnlyWhilePicking = false
        StickerKeyboard.isPicking = false
        assertEquals(listOf(false, false, true), keyboardSwipe(800f, 200f, 400f, 200f))
    }

    @Test
    fun `no page turns while the card or the search takes the keys`() {
        StickerKeyboard.isOpen = true
        StickerKeyboard.keyHandler = { _, _ -> true }
        assertEquals(listOf(false, false, false), keyboardSwipe(800f, 200f, 400f, 200f))
    }
}
