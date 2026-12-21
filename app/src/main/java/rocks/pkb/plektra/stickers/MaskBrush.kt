package rocks.pkb.plektra.stickers

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The brush of the hand-painted background mask: one byte per pixel, 0 = removed, 255 = kept.
 * Erasing lowers values and restoring raises them, each to what the brush covers, so going over
 * the same place again does not spread its soft edge.
 */
internal object MaskBrush {

    /** Pixels changed by a brush step: [left, right) × [top, bottom). */
    data class Dirty(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun union(other: Dirty?): Dirty = if (other == null) this else
            Dirty(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))
    }

    /** Paints a disc of [radius] around ([cx], [cy]) in pixel coordinates; null when it misses the picture. */
    fun dab(mask: ByteArray, width: Int, height: Int, cx: Float, cy: Float, radius: Float, erase: Boolean): Dirty? {
        val reach = radius + 1f
        val left = max(0, floor(cx - reach).toInt())
        val top = max(0, floor(cy - reach).toInt())
        val right = min(width, ceil(cx + reach).toInt() + 1)
        val bottom = min(height, ceil(cy + reach).toInt() + 1)
        if (left >= right || top >= bottom) return null
        for (y in top until bottom) {
            for (x in left until right) {
                val distance = hypot(x + 0.5f - cx, y + 0.5f - cy)
                val coverage = (radius + 0.5f - distance).coerceIn(0f, 1f)
                if (coverage <= 0f) continue
                val i = y * width + x
                val old = mask[i].toInt() and 0xFF
                val new = if (erase) min(old, (255 * (1f - coverage)).roundToInt()) else max(old, (255 * coverage).roundToInt())
                mask[i] = new.toByte()
            }
        }
        return Dirty(left, top, right, bottom)
    }

    /** Paints from one point to the next with dabs close enough to leave no gaps. */
    fun line(
        mask: ByteArray, width: Int, height: Int,
        x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, erase: Boolean,
    ): Dirty? {
        val step = max(0.5f, radius / 3f)
        val count = max(1, ceil(hypot(x1 - x0, y1 - y0) / step).toInt())
        var dirty: Dirty? = null
        for (i in 0..count) {
            val t = i.toFloat() / count
            dab(mask, width, height, x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, radius, erase)?.let { dirty = it.union(dirty) }
        }
        return dirty
    }
}

/** Undo and redo for the mask, one step per stroke, keeping the latest [limit] steps. */
internal class MaskHistory(private val limit: Int = 30) {
    private val undoSteps = ArrayDeque<ByteArray>()
    private val redoSteps = ArrayDeque<ByteArray>()

    val canUndo get() = undoSteps.isNotEmpty()
    val canRedo get() = redoSteps.isNotEmpty()

    /** Call before a stroke changes [before]. */
    fun record(before: ByteArray) {
        undoSteps.addLast(before.copyOf())
        while (undoSteps.size > limit) undoSteps.removeFirst()
        redoSteps.clear()
    }

    fun undo(current: ByteArray): ByteArray? {
        val previous = undoSteps.removeLastOrNull() ?: return null
        redoSteps.addLast(current.copyOf())
        return previous
    }

    fun redo(current: ByteArray): ByteArray? {
        val next = redoSteps.removeLastOrNull() ?: return null
        undoSteps.addLast(current.copyOf())
        return next
    }

    /** Takes back the last recorded step (a stroke cancelled by a second finger): the mask before it. */
    fun dropLast(): ByteArray? = undoSteps.removeLastOrNull()
}
