package rocks.pkb.plektra.cursor

import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Plektra VU (F2): turns a swipe on the touch keyboard into arrows, for the cursor Plektra moves
 * itself (notes/con-tro-thiet-ke.md, F2).
 * - The direction is locked once the finger went [LOCK_SHARE] of the pad's width and kept until it
 *   lifts, so a slanted swipe sideways (18–42 % in the logs) never changes the line.
 * - Sideways: one character per [CHAR_SHARE], up to twice as far when quick. Up and down: one line
 *   per [LINE_SHARE], at most one line per move of the finger, the rest with the next moves.
 * Distances are shares of [span], the width of the pad in the units of x and y.
 */
internal class CursorSwiper {

    /** [count] times the arrow [keyCode]. */
    data class Step(val keyCode: Int, val count: Int)

    private enum class Axis { NONE, HORIZONTAL, VERTICAL }

    /** 1 = 100 %; twice as sensitive moves twice as far. */
    @Volatile
    var sensitivity = 1f

    private var active = false
    private var axis = Axis.NONE
    private var span = 1f
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var speed = 0f

    /** Arrows still owed, signed: + is right or down. */
    private var owed = 0f

    fun onDown(timeMs: Long, x: Float, y: Float, span: Float) {
        active = span > 0f
        this.span = span
        axis = Axis.NONE
        startX = x; startY = y
        lastX = x; lastY = y
        lastTime = timeMs
        speed = 0f
        owed = 0f
    }

    /** The finger moved; the arrows that makes, or null. */
    fun onMove(timeMs: Long, x: Float, y: Float): Step? {
        if (!active) return null
        val dt = (timeMs - lastTime).coerceAtLeast(MIN_DT_MS)
        if (axis == Axis.NONE) {
            val dx = x - startX
            val dy = y - startY
            if (max(abs(dx), abs(dy)) < LOCK_SHARE * span) return null
            axis = if (abs(dy) > VERTICAL_BIAS * abs(dx)) Axis.VERTICAL else Axis.HORIZONTAL
            // The way to the lock counts too, at the plain rate.
            owed = if (axis == Axis.HORIZONTAL) dx / (CHAR_SHARE * span) else dy / (LINE_SHARE * span)
            owed *= sensitivity
        } else if (axis == Axis.HORIZONTAL) {
            val moved = x - lastX
            speed = (speed + abs(moved) / span / dt) / 2
            owed += moved / (CHAR_SHARE * span) * gain(speed) * sensitivity
        } else {
            owed += (y - lastY) / (LINE_SHARE * span) * sensitivity
        }
        lastX = x; lastY = y
        lastTime = timeMs
        val most = if (axis == Axis.HORIZONTAL) MAX_CHARS else 1
        val count = min(abs(owed).toInt(), most)
        if (count == 0) return null
        val forward = owed > 0
        owed -= if (forward) count else -count
        // What one move cannot send must not run on long after the finger turned back.
        owed = owed.coerceIn(-MAX_OWED, MAX_OWED)
        return Step(
            when {
                axis == Axis.HORIZONTAL && forward -> KeyEvent.KEYCODE_DPAD_RIGHT
                axis == Axis.HORIZONTAL -> KeyEvent.KEYCODE_DPAD_LEFT
                forward -> KeyEvent.KEYCODE_DPAD_DOWN
                else -> KeyEvent.KEYCODE_DPAD_UP
            },
            count,
        )
    }

    /** The finger lifted, or a key was pressed: no more arrows from this touch. */
    fun cancel() {
        active = false
    }

    private fun gain(sharePerMs: Float): Float =
        1f + ((sharePerMs - SLOW_SHARE_PER_MS) / (FAST_SHARE_PER_MS - SLOW_SHARE_PER_MS)).coerceIn(0f, 1f) * (FAST_GAIN - 1f)

    companion object {
        /** No arrow before this far; the same as a tap's most slide, so a tap moves nothing. */
        const val LOCK_SHARE = CursorModeTracker.OWN_TAP_MAX_SHARE
        /** Up or down only when it is this many times more than sideways. */
        const val VERTICAL_BIAS = 1.5f
        /** ~60 px of 1440 a character; Unihertz: ~65 px (F0). */
        const val CHAR_SHARE = 60f / 1440f
        /** ~140 px a line; Unihertz: ~150 px (F0). */
        const val LINE_SHARE = 140f / 1440f
        /** Up to 1.2 px/ms no speed-up; from 3 px/ms on [FAST_GAIN]. */
        const val SLOW_SHARE_PER_MS = 1.2f / 1440f
        const val FAST_SHARE_PER_MS = 3f / 1440f
        const val FAST_GAIN = 2f
        const val MAX_CHARS = 12
        private const val MAX_OWED = 3f
        private const val MIN_DT_MS = 4L
    }
}
