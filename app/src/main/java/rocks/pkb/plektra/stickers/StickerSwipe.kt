package rocks.pkb.plektra.stickers

import android.view.MotionEvent
import kotlin.math.abs

/**
 * Plektra VU, batch E item 4 (build 3): a swipe across the Titan 2's touch keyboard turns the page of
 * the open sticker strip. Positions come from Plektra's trackpad input (the keyboard window on
 * Android 16, or Shizuku).
 *
 * The strip does not follow the finger: the swipe is judged when the finger lifts. Only a swipe that
 * is mostly sideways and long (or quick) enough turns the page; anything else, a swipe up included,
 * is left to Plektra's own trackpad gestures. A swipe that starts within [typingGuardMs] of a key
 * press, or during which a key is pressed, is a finger resting on the keys while typing and is
 * ignored.
 */
internal class StickerSwipe(
    private val typingGuardMs: Long = TYPING_GUARD_MS,
    private val minShare: Float = MIN_SHARE,
    private val flingShare: Float = FLING_SHARE,
    private val flingSharePerMs: Float = FLING_SHARE_PER_MS,
) {
    private var startX = 0f
    private var startY = 0f
    private var startTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var touching = false

    /**
     * One position of the finger: [action] is a [MotionEvent] action, [span] the width of the pad in
     * the same units as [x] and [y], times in uptime milliseconds. Returns the page step when the
     * finger lifts at the end of a page-turning swipe: +1 for the next page (finger moved left, as on
     * a touch screen), -1 for the previous one, 0 otherwise.
     */
    fun onMotion(action: Int, x: Float, y: Float, span: Float, timeMs: Long, lastKeyTimeMs: Long): Int {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                startX = x; startY = y; startTime = timeMs
                lastX = x; lastY = y; lastTime = timeMs
                return 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (!touching) {
                    // A move with no touch before it (the start was missed): start here.
                    onMotion(MotionEvent.ACTION_DOWN, x, y, span, timeMs, lastKeyTimeMs)
                    return 0
                }
                lastX = x; lastY = y; lastTime = timeMs
                return 0
            }
            MotionEvent.ACTION_UP -> {
                if (!touching) return 0
                touching = false
                return judge(span, lastKeyTimeMs)
            }
            MotionEvent.ACTION_CANCEL -> {
                touching = false
                return 0
            }
            else -> return 0
        }
    }

    fun reset() {
        touching = false
    }

    private fun judge(span: Float, lastKeyTimeMs: Long): Int {
        if (span <= 0f) return 0
        // Typing: the finger touched down just after a key, or a key went down during the swipe.
        if (lastKeyTimeMs > 0L && startTime - lastKeyTimeMs < typingGuardMs) return 0
        val dx = lastX - startX
        val dy = lastY - startY
        if (abs(dx) < 2f * abs(dy)) return 0 // up, down or slanted: not ours
        val share = abs(dx) / span
        val durationMs = (lastTime - startTime).coerceAtLeast(1L)
        val long = share >= minShare
        val quick = share >= flingShare && share / durationMs >= flingSharePerMs
        if (!long && !quick) return 0
        return if (dx < 0f) +1 else -1
    }

    companion object {
        /** A swipe that starts this soon after a key press is ignored (finger resting while typing). */
        const val TYPING_GUARD_MS = 500L
        /** A swipe across this share of the pad turns the page… */
        const val MIN_SHARE = 0.30f
        /** …or a shorter one, at least this share, made quickly. */
        const val FLING_SHARE = 0.15f
        /** Quick: this share of the pad per millisecond (about 2 px/ms on a 1440-wide pad). */
        const val FLING_SHARE_PER_MS = 0.0015f
    }
}
