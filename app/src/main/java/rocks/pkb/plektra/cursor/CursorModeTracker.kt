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
 * F2: with [Source.PLEKTRA] Plektra moves the cursor itself ([CursorSwiper]), so a double tap is the
 * sure sign: it turns the mode [Mode.ON] or off, there is no [Mode.MAYBE], and typing ends the mode.
 * Such touches, and any while [selecting], are the cursor's from the start ([ownsTouch]).
 * Times are uptime milliseconds; [span] is the width of the touch pad in its own units.
 */
internal class CursorModeTracker(
    @Volatile var source: Source = Source.PLEKTRA,
    private val tapMaxMs: Long = TAP_MAX_MS,
    private val tapMaxShare: Float = TAP_MAX_SHARE,
    private val doubleTapGapMs: Long = DOUBLE_TAP_GAP_MS,
    private val maybeTimeoutMs: Long = MAYBE_TIMEOUT_MS,
    /** No arrow for this long ends [Mode.ON]; set from the settings (30 or 60 s). */
    @Volatile var onTimeoutMs: Long = ON_TIMEOUT_MS,
    private val exitSwipeShare: Float = EXIT_SWIPE_SHARE,
) {
    enum class Mode { OFF, MAYBE, ON }

    /** Who moves the cursor (F2). */
    enum class Source { PLEKTRA, UNIHERTZ }

    var mode = Mode.OFF
        private set

    /** F1b: arrows select text instead of only moving the cursor. Never true with [Mode.OFF]. */
    @Volatile
    var selecting = false
        private set
    private var modeSince = 0L
    private var lastArrowTime = Long.MIN_VALUE / 2

    @Volatile
    var touching = false
        private set
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var maxDistance = 0f
    private var arrowInTouch = false
    private var keyInTouch = false
    private var lastTapUp = -1L
    private var lastHardKeyTime = Long.MIN_VALUE / 2
    private var firstTapX = 0f
    private var firstTapY = 0f

    /** The last press or release of a real key, for [TYPING_GUARD_MS]. */
    private var lastKeyTime = Long.MIN_VALUE / 2

    /** F2: Plektra turns this touch into arrows; stays so until the finger lifts. */
    @Volatile
    var ownsTouch = false
        private set

    /** An arrow key from the touch pad: the Cursor assistant moved the cursor. */
    @Synchronized
    fun onArrow(timeMs: Long) {
        lastArrowTime = timeMs
        if (touching) arrowInTouch = true
        setMode(Mode.ON, timeMs)
    }

    /** F2: Plektra itself moved the cursor, or the selection. */
    @Synchronized
    fun onOwnMove(timeMs: Long) {
        lastArrowTime = timeMs
    }

    /**
     * A key pressed on the real keys (not a modifier), so touches now are not taps. [typed]: it types
     * a character, which ends the mode when Plektra moves the cursor. (Unihertz's mode goes on.)
     */
    @Synchronized
    fun onHardKey(timeMs: Long, typed: Boolean = false) {
        onModifierKey(timeMs)
        selecting = false
        if (typed && source == Source.PLEKTRA) setMode(Mode.OFF, timeMs)
    }

    /** A real key was released. */
    @Synchronized
    fun onKeyUp(timeMs: Long) {
        lastKeyTime = timeMs
    }

    /** Shift, Ctrl, Alt, Sym: pressing one touches the pad as well, which is no tap. */
    @Synchronized
    fun onModifierKey(timeMs: Long) {
        lastHardKeyTime = timeMs
        lastKeyTime = timeMs
        lastTapUp = -1L
        if (touching) keyInTouch = true
    }

    /**
     * Shift pressed alone (F1b): selecting on or off. False when the mode is off. While selecting
     * Plektra turns the swipes into arrows itself (F2), so the mode is sure. With Unihertz's mode,
     * which Shift has probably ended, selecting off ends the mode too.
     */
    @Synchronized
    fun toggleSelecting(timeMs: Long): Boolean {
        if (mode == Mode.OFF) return false
        val on = !selecting
        setMode(if (on || source == Source.PLEKTRA) Mode.ON else Mode.OFF, timeMs)
        selecting = on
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
        ownsTouch = mode != Mode.OFF && (source == Source.PLEKTRA || selecting)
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
    fun onTouchUp(timeMs: Long, x: Float, y: Float, span: Float, cancelled: Boolean = false): Boolean {
        val owned = ownsTouch
        ownsTouch = false
        if (!touching) return owned || mode == Mode.ON
        onTouchMove(x, y)
        touching = false
        val share = if (span > 0f) maxDistance / span else 1f
        val cursorSwipe = owned || arrowInTouch || mode == Mode.ON
        val own = source == Source.PLEKTRA
        val tap = !cancelled && !keyInTouch && !arrowInTouch && timeMs - downTime <= tapMaxMs &&
            share <= (if (!own) tapMaxShare else if (mode == Mode.OFF) OWN_FIRST_TAP_MAX_SHARE else OWN_TAP_MAX_SHARE) &&
            // Right after typing, a finger that brushes the keys is no way into the mode (F2).
            (mode != Mode.OFF || downTime - lastKeyTime >= TYPING_GUARD_MS)
        if (tap) {
            val near = !own || max(abs(downX - firstTapX), abs(downY - firstTapY)) <= OWN_TAPS_APART_SHARE * span
            if (near && lastTapUp >= 0 && downTime - lastTapUp in 0..doubleTapGapMs) {
                lastTapUp = -1L
                setMode(if (mode != Mode.OFF) Mode.OFF else if (own) Mode.ON else Mode.MAYBE, timeMs)
            } else {
                lastTapUp = timeMs
                firstTapX = downX
                firstTapY = downY
            }
        } else {
            lastTapUp = -1L
            // A long swipe that moved no cursor: the Cursor assistant is not on.
            if (!own && !owned && !arrowInTouch && !keyInTouch && share >= exitSwipeShare) setMode(Mode.OFF, timeMs)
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
            Mode.MAYBE -> if (nowMs - modeSince >= maybeTimeoutMs) setMode(Mode.OFF, nowMs)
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
        /** No arrow for this long: the mode probably ended with a double tap that was missed. */
        const val ON_TIMEOUT_MS = 60_000L
        /** A swipe this long (share of the pad's width) with no arrow: the mode is off. */
        const val EXIT_SWIPE_SHARE = 0.25f
        /** A key pressed this shortly before a touch made the touch (pressing a key touches the pad). */
        const val KEY_BEFORE_TOUCH_MS = 60L
        /** Titan's swipe key comes right at the end of the swipe that brought arrows. */
        const val ARROW_AFTERGLOW_MS = 300L
        /** F2: in Plektra's own mode a tap slides at most this share (~72 px); any further moves the cursor. */
        const val OWN_TAP_MAX_SHARE = 0.05f
        /** Taps that start the mode may slide more (~100 px): one in the F0 log slid 97 px… */
        const val OWN_FIRST_TAP_MAX_SHARE = 0.07f
        /** …and the two taps are at most this far apart (up to 8.4 % in the logs). */
        const val OWN_TAPS_APART_SHARE = 0.12f
        /** A double tap that starts this soon after a key was pressed or released turns no mode on. */
        const val TYPING_GUARD_MS = 700L
    }
}
