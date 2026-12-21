package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessengerTrialsTest {

    private val sides = listOf(256, 224, 192, 160)
    private val colours = listOf(256, 128, 64, 32, 16, 8)

    /** A made-up size: grows with the area and the colour count. */
    private fun size(side: Int, count: Int) = side * side / 8 + count * 20

    @Test
    fun `the colour count nearest the target is picked on the largest side that reaches it`() {
        // 256 px: 8192 + 20 per colour → 64 colours (9472) is nearest 9 KB (9216); 32 gives 8832.
        assertEquals(256 to 64, MessengerTrials.closest(9 * 1024, sides, colours, ::size))
        assertEquals(256 to 8, MessengerTrials.closest(8192 + 100, sides, colours, ::size))
    }

    @Test
    fun `a target too small for the largest side moves to a smaller side`() {
        // 6 KB: 256 px is at least 8352 even with 8 colours; 224 px is 6272 + colours.
        val (side, count) = MessengerTrials.closest(6 * 1024, sides, colours, ::size)
        assertEquals(224, side)
        assertEquals(8, count)
    }

    @Test
    fun `only the colour counts needed are tried`() {
        val tried = mutableListOf<Pair<Int, Int>>()
        MessengerTrials.closest(20_000, sides, colours) { s, c -> tried += s to c; size(s, c) }
        assertTrue(tried.toString(), tried.all { it.first == 256 })
    }

    @Test
    fun `the palette png keeps to the colour limit`() {
        val pixels = IntArray(64 * 64) { i -> (0xFF shl 24) or (i * 2654435761L).toInt().and(0xFFFFFF) }
        assertEquals(255, PalettePng.colourCount(PalettePng.encode(pixels, 64, 64)) - 1)
        assertEquals(31, PalettePng.colourCount(PalettePng.encode(pixels, 64, 64, 32)) - 1)
        assertTrue(PalettePng.encode(pixels, 64, 64, 32).size < PalettePng.encode(pixels, 64, 64).size)
    }
}
