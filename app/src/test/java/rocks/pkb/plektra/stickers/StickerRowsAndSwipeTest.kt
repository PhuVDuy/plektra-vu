package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import rocks.pkb.plektra.stickers.StickerStripModel.KeyAction

/** E3 (2–3 rows) and E4 (swiping on the touch keyboard). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StickerRowsAndSwipeTest {

    @After
    fun tearDown() {
        StickerKeyboard.isOpen = false
    }

    @Test
    fun `rows go 1, 2, 3, 1 and are remembered`() {
        var catalog = StickerCatalog()
        assertEquals(1, catalog.stripRows)
        catalog = catalog.withNextStripRows()
        assertEquals(2, catalog.stripRows)
        catalog = catalog.withNextStripRows()
        assertEquals(3, catalog.stripRows)
        assertEquals(1, catalog.withNextStripRows().stripRows)
        assertEquals(3, StickerCatalog.fromJson(catalog.toJson()).stripRows)
    }

    @Test
    fun `each row of keys sends its row of stickers`() {
        assertEquals(KeyAction.Send(0), StickerStripModel.keyAction(KeyEvent.KEYCODE_Q, false, rows = 3))
        assertEquals(KeyAction.Send(10), StickerStripModel.keyAction(KeyEvent.KEYCODE_A, false, rows = 3))
        assertEquals(KeyAction.Send(18), StickerStripModel.keyAction(KeyEvent.KEYCODE_L, false, rows = 3))
        assertEquals(KeyAction.Send(26), StickerStripModel.keyAction(KeyEvent.KEYCODE_M, false, rows = 3))
        assertEquals(KeyAction.OpenCard(21), StickerStripModel.keyAction(KeyEvent.KEYCODE_X, false, shift = true, rows = 3))
        // Rows not shown: the letters type as before.
        assertEquals(KeyAction.Send(12), StickerStripModel.keyAction(KeyEvent.KEYCODE_D, false, rows = 2))
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_Z, false, rows = 2))
        assertEquals(KeyAction.LeaveAndType, StickerStripModel.keyAction(KeyEvent.KEYCODE_A, false, rows = 1))
        assertEquals(KeyAction.CycleRows, StickerStripModel.keyAction(KeyEvent.KEYCODE_SPACE, false, shift = true))
    }

    @Test
    fun `labels and positions follow the columns`() {
        assertEquals("Q", StickerStripModel.slotLabel(0, 0))
        assertEquals("S", StickerStripModel.slotLabel(1, 1))
        assertEquals("M", StickerStripModel.slotLabel(2, 6))
        assertNull(StickerStripModel.slotLabel(2, 7))
        // 3 rows, columns fill top to bottom: column 4 starts at position 12.
        assertEquals(12, StickerStripModel.positionOf(0, rows = 3, firstColumn = 4))
        assertEquals(13, StickerStripModel.positionOf(10, rows = 3, firstColumn = 4))
        assertEquals(17, StickerStripModel.positionOf(21, rows = 3, firstColumn = 4))
        assertEquals(5, StickerStripModel.positionOf(5, rows = 1, firstColumn = 0))
    }

    @Test
    fun `a finger moving left shows later stickers`() {
        val swipe = StickerSwipe(speed = 1f)
        assertEquals(0f, swipe.onMotion(MotionEvent.ACTION_DOWN, 800f, 1000f), 0f)
        assertEquals(0.2f, swipe.onMotion(MotionEvent.ACTION_MOVE, 600f, 1000f), 1e-6f)
        assertEquals(-0.1f, swipe.onMotion(MotionEvent.ACTION_MOVE, 700f, 1000f), 1e-6f)
        assertEquals(0f, swipe.onMotion(MotionEvent.ACTION_UP, 700f, 1000f), 0f)
        // A move with no touch before it only sets the start.
        assertEquals(0f, swipe.onMotion(MotionEvent.ACTION_MOVE, 100f, 1000f), 0f)
    }

    @Test
    fun `trackpad motion is taken only while the strip is open`() {
        StickerKeyboard.isOpen = false
        assertFalse(StickerKeyboard.onTrackpadMotion(MotionEvent.ACTION_DOWN, 10f, 1000f))
        assertFalse(StickerKeyboard.onTrackpadMotion(MotionEvent.ACTION_UP, 10f, 1000f))
        StickerKeyboard.isOpen = true
        assertTrue(StickerKeyboard.onTrackpadMotion(MotionEvent.ACTION_DOWN, 10f, 1000f))
        assertTrue(StickerKeyboard.onTrackpadMotion(MotionEvent.ACTION_MOVE, 300f, 1000f))
        assertTrue(StickerKeyboard.onTrackpadMotion(MotionEvent.ACTION_UP, 300f, 1000f))
    }
}
