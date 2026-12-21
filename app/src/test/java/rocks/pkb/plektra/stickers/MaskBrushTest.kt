package rocks.pkb.plektra.stickers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskBrushTest {

    private fun full(w: Int, h: Int) = ByteArray(w * h) { 255.toByte() }
    private fun at(mask: ByteArray, w: Int, x: Int, y: Int) = mask[y * w + x].toInt() and 0xFF

    @Test
    fun `erasing clears a disc with a soft edge and leaves the rest`() {
        val mask = full(40, 40)
        val dirty = MaskBrush.dab(mask, 40, 40, 20f, 20f, 5f, erase = true)!!
        assertEquals(0, at(mask, 40, 20, 20))
        assertEquals(0, at(mask, 40, 23, 20))
        assertEquals(255, at(mask, 40, 30, 20))
        assertEquals(255, at(mask, 40, 0, 0))
        val edge = at(mask, 40, 24, 20) // pixel centre 4.5 from the middle: half covered
        assertTrue("edge $edge", edge in 1..254)
        assertTrue(dirty.left <= 15 && dirty.right >= 25 && dirty.top <= 15 && dirty.bottom >= 25)
    }

    @Test
    fun `restoring brings back what was erased`() {
        val mask = ByteArray(40 * 40)
        MaskBrush.dab(mask, 40, 40, 10f, 10f, 4f, erase = false)
        assertEquals(255, at(mask, 40, 10, 10))
        assertEquals(0, at(mask, 40, 30, 30))
    }

    @Test
    fun `painting over the same place does not spread the edge`() {
        val once = full(30, 30)
        MaskBrush.dab(once, 30, 30, 15f, 15f, 6f, erase = true)
        val many = full(30, 30)
        repeat(5) { MaskBrush.dab(many, 30, 30, 15f, 15f, 6f, erase = true) }
        assertArrayEquals(once, many)
    }

    @Test
    fun `a stroke leaves no gaps between its ends`() {
        val mask = full(100, 20)
        MaskBrush.line(mask, 100, 20, 10f, 10f, 90f, 10f, 3f, erase = true)
        for (x in 10..90) assertEquals("x=$x", 0, at(mask, 100, x, 10))
        assertEquals(255, at(mask, 100, 95, 10))
    }

    @Test
    fun `painting outside the picture changes nothing`() {
        val mask = full(10, 10)
        assertNull(MaskBrush.dab(mask, 10, 10, -50f, -50f, 5f, erase = true))
        assertArrayEquals(full(10, 10), mask)
        // Partly outside: clipped to the picture.
        val dirty = MaskBrush.dab(mask, 10, 10, 0f, 0f, 3f, erase = true)!!
        assertEquals(0, dirty.left)
        assertEquals(0, dirty.top)
        assertEquals(0, at(mask, 10, 0, 0))
    }

    @Test
    fun `undo and redo walk through the strokes`() {
        val history = MaskHistory(limit = 30)
        var mask = byteArrayOf(1, 1)
        history.record(mask); mask = byteArrayOf(2, 2)
        history.record(mask); mask = byteArrayOf(3, 3)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)
        mask = history.undo(mask)!!
        assertArrayEquals(byteArrayOf(2, 2), mask)
        mask = history.undo(mask)!!
        assertArrayEquals(byteArrayOf(1, 1), mask)
        assertNull(history.undo(mask))
        mask = history.redo(mask)!!
        assertArrayEquals(byteArrayOf(2, 2), mask)
        // A new stroke forgets what could be redone.
        history.record(mask); mask = byteArrayOf(9, 9)
        assertFalse(history.canRedo)
    }

    @Test
    fun `history keeps only the latest steps`() {
        val history = MaskHistory(limit = 3)
        var mask = byteArrayOf(0)
        for (i in 1..5) { history.record(mask); mask = byteArrayOf(i.toByte()) }
        var steps = 0
        while (true) { mask = history.undo(mask) ?: break; steps++ }
        assertEquals(3, steps)
        assertArrayEquals(byteArrayOf(2), mask)
    }

    @Test
    fun `a cancelled stroke is taken back without a redo step`() {
        val history = MaskHistory()
        val before = byteArrayOf(5)
        history.record(before)
        val restored = history.dropLast()!!
        assertArrayEquals(before, restored)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
    }
}
