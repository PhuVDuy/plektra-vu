package rocks.pkb.plektra.cursor

import kotlin.math.abs
import kotlin.math.max

/**
 * Plektra VU (F1): whether Unihertz's Cursor assistant is moving the cursor, and whether a swipe on
 * the touch keyboard belongs to it.
 *
 * In cursor mode the Cursor assistant turns swipes on the touch keyboard into arrow keys from the
 * `touchPad` device, which reach the keyboard while the finger is still down (F0). So:
 * - a swipe that brought an arrow from the touch pad is the Cursor assistant's: Plektra makes no
 *   gesture of its own of it ([onTouchUp] says so), nor of any swipe while the mode is [Mode.ON];
 * - an arrow from the touch pad turns the mode [Mode.ON]: the sure sign;
 * - a double tap, with Unihertz's looser limits, only shows the mode early ([Mode.MAYBE]), or ends it;
 * - the mode corrects itself: [Mode.MAYBE] with no arrow for [maybeTimeoutMs], [Mode.ON] with no
 *   arrow for [onTimeoutMs], or a long swipe that brought no arrow, turn it [Mode.OFF].
 * F1b: a press of Shift alone turns [selecting] on and off while the mode is not off.
 * Times are uptime milliseconds; [span] is the width of the touch pad in its own units.
 */
internal class CursorModeTracker(
    private val tapMaxMs: Long = TAP_MAX_MS,
    private val tapMaxShare: Float = TAP_MAX_SHARE,
    private val doubleTapGapMs: Long = DOUBLE_TAP_GAP_MS,
    private val maybeTimeoutMs: Long = MAYBE_TIMEOUT_MS,
    /** No arrow for this long ends [Mode.ON]; set from the settings (30 or 60 s). */
    @Volatile var onTimeoutMs: Long = ON_TIMEOUT_MS,
    private val exitSwipeShare: Float = EXIT_SWIPE_SHARE,
) {
    enum class Mode { OFF, MAYBE, ON }

    var mode = Mode.OFF
        private set

    /** F1b: arrows select text instead of only moving the cursor. Never true with [Mode.OFF]. */
    @Volatile
    var selecting = false
        private set
    private var modeSince = 0L
    private var lastArrowTime = Long.MIN_VALUE / 2

    private var touching = false
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var maxDistance = 0f
    private var arrowInTouch = false
    private var keyInTouch = false
    private var lastTapUp = -1L
    private var lastHardKeyTime = Long.MIN_VALUE / 2

    /** An arrow key from the touch pad: the Cursor assistant moved the cursor. */
    @Synchronized
    fun onArrow(timeMs: Long) {
        lastArrowTime = timeMs
        if (touching) arrowInTouch = true
        setMode(Mode.ON, timeMs)
    }

    /** A key pressed on the real keys (not a modifier): typing, so touches now are not taps. */
    @Synchronized
    fun onHardKey(timeMs: Long) {
        onModifierKey(timeMs)
        selecting = false
    }

    /** Shift, Ctrl, Alt, Sym: pressing one touches the pad as well, which is no tap. */
    @Synchronized
    fun onModifierKey(timeMs: Long) {
        lastHardKeyTime = timeMs
        lastTapUp = -1L
        if (touching) keyInTouch = true
    }

    /** Shift pressed alone (F1b): selecting on or off. False when the mode is off. */
    @Synchronized
    fun toggleSelecting(timeMs: Long): Boolean {
        if (mode == Mode.OFF) return false
        selecting = !selecting
        modeSince = timeMs
        return true
    }

    @Synchronized
    fun onTouchDown(timeMs: Long, x: Float, y: Float) {
        touching = true
        downTime = timeMs
        downX = x
        downY = y
        maxDistance = 0f
        arrowInTouch = false
        keyInTouch = timeMs - lastHardKeyTime in 0..KEY_BEFORE_TOUCH_MS
    }

    @Synchronized
    fun onTouchMove(x: Float, y: Float) {
        if (!touching) return
        maxDistance = max(maxDistance, max(abs(x - downX), abs(y - downY)))
    }

    /**
     * The finger lifted. True when the swipe is the Cursor assistant's, so Plektra must not make a
     * gesture of it (pick a suggestion, turn the sticker page, delete a word).
     */
    @Synchronized
    fun onTouchUp(timeMs: Long, x: Float, y: Float, span: Float): Boolean {
        if (!touching) return mode == Mode.ON
        onTouchMove(x, y)
        touching = false
        val share = if (span > 0f) maxDistance / span else 1f
        val cursorSwipe = arrowInTouch || mode == Mode.ON
        val tap = !keyInTouch && !arrowInTouch && timeMs - downTime <= tapMaxMs && share <= tapMaxShare
        if (tap) {
            if (lastTapUp >= 0 && downTime - lastTapUp in 0..doubleTapGapMs) {
                lastTapUp = -1L
                setMode(if (mode == Mode.OFF) Mode.MAYBE else Mode.OFF, timeMs)
            } else {
                lastTapUp = timeMs
            }
        } else {
            lastTapUp = -1L
            // A long swipe that moved no cursor: the Cursor assistant is not on.
            if (!arrowInTouch && !keyInTouch && share >= exitSwipeShare) setMode(Mode.OFF, timeMs)
        }
        return cursorSwipe
    }

    /** Whether a key such as Titan's swipe key `404` comes from the Cursor assistant's swipe. */
    @Synchronized
    fun inCursorSwipe(timeMs: Long): Boolean =
        mode == Mode.ON || (touching && arrowInTouch) || timeMs - lastArrowTime in 0..ARROW_AFTERGLOW_MS

    /** Ends a mode that was not confirmed in time; call now and then. */
    @Synchronized
    fun refresh(nowMs: Long) {
        when (mode) {
            Mode.MAYBE -> if (nowMs - modeSince >= if (selecting) SELECT_WAIT_MS else maybeTimeoutMs) setMode(Mode.OFF, nowMs)
            Mode.ON -> if (!touching && nowMs - max(lastArrowTime, modeSince) >= onTimeoutMs) setMode(Mode.OFF, nowMs)
            Mode.OFF -> Unit
        }
    }

    /** The field changed or the keyboard closed. */
    @Synchronized
    fun reset() {
        mode = Mode.OFF
        selecting = false
        touching = false
        lastTapUp = -1L
    }

    private fun setMode(next: Mode, timeMs: Long) {
        if (mode == next) {
            if (next == Mode.ON) modeSince = timeMs
            return
        }
        mode = next
        modeSince = timeMs
        if (next == Mode.OFF) selecting = false
    }

    companion object {
        /** A tap is at most this long… */
        const val TAP_MAX_MS = 300L
        /** …and slides at most this share of the pad's width (Unihertz counts taps that slide ~100 px). */
        const val TAP_MAX_SHARE = 0.08f
        /** Most time between the lift of the first tap and the touch of the second. */
        const val DOUBLE_TAP_GAP_MS = 300L
        /** A double tap with no arrow after it for this long was not the Cursor assistant's. */
        const val MAYBE_TIMEOUT_MS = 3_000L
        /** Selecting was asked for before the first arrow: the mode is likely, so wait longer for it. */
        const val SELECT_WAIT_MS = 10_000L
        /** No arrow for this long: the mode probably ended with a double tap that was missed. */
        const val ON_TIMEOUT_MS = 60_000L
        /** A swipe this long (share of the pad's width) with no arrow: the mode is off. */
        const val EXIT_SWIPE_SHARE = 0.25f
        /** A key pressed this shortly before a touch made the touch (pressing a key touches the pad). */
        const val KEY_BEFORE_TOUCH_MS = 60L
        /** Titan's swipe key comes right at the end of the swipe that brought arrows. */
        const val ARROW_AFTERGLOW_MS = 300L
    }
}
