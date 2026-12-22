package rocks.pkb.plektra.stickers

import android.view.MotionEvent

/**
 * Plektra VU, batch E item 4: a finger moving across the Titan 2's touch keyboard scrolls the open
 * sticker strip, live. Positions come from Plektra's trackpad input (the keyboard window on
 * Android 16, or Shizuku); this turns them into how far to scroll, as a share of the strip's width.
 */
internal class StickerSwipe(private val speed: Float = SPEED) {
    private var lastX: Float? = null

    /**
     * One position of the finger ([action] is a [MotionEvent] action) on a pad [span] wide. Returns
     * how far to scroll the strip, in strip widths: positive shows later stickers.
     */
    fun onMotion(action: Int, x: Float, span: Float): Float {
        when (action) {
            MotionEvent.ACTION_DOWN -> { lastX = x; return 0f }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { lastX = null; return 0f }
            MotionEvent.ACTION_MOVE -> {
                val last = lastX
                lastX = x
                if (last == null || span <= 0f) return 0f
                // Moving the finger left brings the later stickers in, as on a touch screen.
                return (last - x) / span * speed
            }
            else -> return 0f
        }
    }

    fun reset() {
        lastX = null
    }

    companion object {
        /** A swipe across the whole pad scrolls one and a half strip widths. */
        const val SPEED = 1.5f
    }
}
