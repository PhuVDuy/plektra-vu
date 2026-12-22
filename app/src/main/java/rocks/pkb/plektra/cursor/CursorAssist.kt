package rocks.pkb.plektra.cursor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputConnection
import java.lang.ref.WeakReference
import rocks.pkb.plektra.SettingsManager

/**
 * Plektra VU (F1): works alongside Unihertz's Cursor assistant (design: notes/con-tro-thiet-ke.md).
 * - A swipe of the Cursor assistant makes no gesture of Plektra's ([onTouch]), and Titan's swipe key
 *   `404` at its end deletes nothing ([onKeyDown]).
 * - Shift held while swiping selects; the cursor does not leave the field at its start or end.
 * - After the cursor moved, Telex builds only on what is typed from there ([telex]).
 * - The bar shows the mode ([CursorMark]: its border and a corner label), with a light buzz.
 * All of it can be turned off in Settings → Plektra VU features → Cursor (on by default).
 */
object CursorAssist {

    const val KEY_ENABLED = "vu_cursor_assist"
    const val KEY_HAPTIC = "vu_cursor_assist_haptic"
    const val KEY_RETONE = "vu_cursor_retone"
    const val KEY_TIMEOUT = "vu_cursor_timeout_s"
    val TIMEOUTS = listOf(30, 60)
    const val DEFAULT_TIMEOUT = 60

    internal val tracker = CursorModeTracker()
    internal val telex = TelexFreshWord()

    /** Keys swallowed on the way down, whose release is swallowed too. */
    private val swallowed = mutableSetOf<Int>()
    private val marks = mutableListOf<WeakReference<CursorMark>>()
    private val main = Handler(Looper.getMainLooper())
    private var shownMode = CursorModeTracker.Mode.OFF
    private val refresh = Runnable { tracker.refresh(SystemClock.uptimeMillis()); publish() }

    fun enabled(context: Context): Boolean = SettingsManager.getPreferences(context).getBoolean(KEY_ENABLED, true)

    fun hapticEnabled(context: Context): Boolean = SettingsManager.getPreferences(context).getBoolean(KEY_HAPTIC, true)

    fun setEnabled(context: Context, on: Boolean) {
        SettingsManager.getPreferences(context).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) {
            tracker.reset()
            telex.end()
            publish()
        }
    }

    fun setHapticEnabled(context: Context, on: Boolean) {
        SettingsManager.getPreferences(context).edit().putBoolean(KEY_HAPTIC, on).apply()
    }

    /** After the cursor moved to the end of a word, a Telex tone key edits that word (build 2). */
    fun retoneEnabled(context: Context): Boolean = SettingsManager.getPreferences(context).getBoolean(KEY_RETONE, true)

    fun setRetoneEnabled(context: Context, on: Boolean) {
        SettingsManager.getPreferences(context).edit().putBoolean(KEY_RETONE, on).apply()
    }

    /** Seconds without an arrow after which the mark goes: 30 or 60. */
    fun timeoutSeconds(context: Context): Int =
        SettingsManager.getPreferences(context).getInt(KEY_TIMEOUT, DEFAULT_TIMEOUT).takeIf { it in TIMEOUTS } ?: DEFAULT_TIMEOUT

    fun setTimeoutSeconds(context: Context, seconds: Int) {
        if (seconds !in TIMEOUTS) return
        SettingsManager.getPreferences(context).edit().putInt(KEY_TIMEOUT, seconds).apply()
        tracker.onTimeoutMs = seconds * 1000L
    }

    /** Whether [event] comes from the touch keyboard (where the Cursor assistant's arrows come from). */
    fun fromTouchPad(event: InputEvent?): Boolean =
        event != null && InputDevice.getDevice(event.deviceId)?.name.equals("touchPad", ignoreCase = true)

    /** An arrow of the Cursor assistant: other parts (the sticker strip) leave it to the app. */
    fun isTouchPadArrow(event: KeyEvent?): Boolean = event != null && CursorArrowPolicy.isArrow(event.keyCode) && fromTouchPad(event)

    /**
     * A key on its way down; true when it is swallowed. [onSelect] runs after a Shift + arrow selected,
     * so the keyboard can count Shift as used (it would otherwise capitalise the next letter).
     */
    fun onKeyDown(
        context: Context,
        keyCode: Int,
        event: KeyEvent?,
        ic: InputConnection?,
        shiftHeld: Boolean,
        onSelect: () -> Unit = {},
    ): Boolean {
        if (event == null || !enabled(context)) return false
        tracker.onTimeoutMs = timeoutSeconds(context) * 1000L
        // Only arrows and Titan's swipe keys can be the Cursor assistant's: other keys ask for no device.
        val mayBeFromPad = CursorArrowPolicy.isArrow(keyCode) || CursorArrowPolicy.isTitanSwipeKey(keyCode)
        return handleKeyDown(keyCode, event, mayBeFromPad && fromTouchPad(event), ic, shiftHeld, onSelect)
    }

    /** A key on its way up; true when its press was swallowed. */
    fun onKeyUp(keyCode: Int): Boolean = synchronized(swallowed) { swallowed.remove(keyCode) }

    internal fun handleKeyDown(
        keyCode: Int,
        event: KeyEvent,
        fromPad: Boolean,
        ic: InputConnection?,
        shiftHeld: Boolean,
        onSelect: () -> Unit = {},
    ): Boolean {
        if (!fromPad) {
            if (!KeyEvent.isModifierKey(keyCode)) {
                tracker.onHardKey(event.eventTime)
                when {
                    keyCode == KeyEvent.KEYCODE_DEL -> telex.onDelete()
                    keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> Unit // Telex sees the letter itself
                    else -> telex.end()
                }
            }
            return false
        }
        if (CursorArrowPolicy.isTitanSwipeKey(keyCode)) {
            if (!tracker.inCursorSwipe(event.eventTime)) return false
            swallow(keyCode)
            return true
        }
        if (!CursorArrowPolicy.isArrow(keyCode)) return false
        tracker.onArrow(event.eventTime)
        telex.onCursorMoved()
        publish()
        if (ic == null || event.repeatCount > 0) return false
        val hasSelection = !ic.getSelectedText(0).isNullOrEmpty()
        val back = CursorArrowPolicy.goesBack(keyCode)
        val action = CursorArrowPolicy.decide(
            keyCode = keyCode,
            shiftHeld = shiftHeld,
            hasSelection = hasSelection,
            atStart = if (back && !hasSelection && !shiftHeld) ic.getTextBeforeCursor(1, 0)?.isEmpty() else null,
            atEnd = if (!back && !hasSelection && !shiftHeld) ic.getTextAfterCursor(1, 0)?.isEmpty() else null,
        )
        return when (action) {
            CursorArrowPolicy.Action.PASS -> false
            CursorArrowPolicy.Action.BLOCK -> {
                swallow(keyCode)
                true
            }
            CursorArrowPolicy.Action.SELECT -> {
                sendShiftArrow(ic, keyCode)
                swallow(keyCode)
                onSelect()
                true
            }
        }
    }

    /**
     * Shift down, the arrow with Shift, Shift up: a text view selects from the Shift key it was sent,
     * other editors (web pages, Compose) from the Shift on the arrow. With Shift no focus moves.
     */
    private fun sendShiftArrow(ic: InputConnection, keyCode: Int) {
        val time = SystemClock.uptimeMillis()
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        ic.beginBatchEdit()
        ic.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, shift))
        ic.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, keyCode, 0, shift))
        ic.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, keyCode, 0, shift))
        ic.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        ic.endBatchEdit()
    }

    private fun swallow(keyCode: Int) {
        synchronized(swallowed) { swallowed += keyCode }
    }

    /**
     * A touch on the touch keyboard (both ways Plektra reads it). True when the finger lifts at the
     * end of a swipe of the Cursor assistant: the caller then makes no gesture of it.
     */
    fun onTouch(context: Context, action: Int, x: Float, y: Float, span: Float, timeMs: Long): Boolean {
        if (!enabled(context)) return false
        return handleTouch(action, x, y, span, timeMs)
    }

    internal fun handleTouch(action: Int, x: Float, y: Float, span: Float, timeMs: Long): Boolean {
        val result = when (action) {
            MotionEvent.ACTION_DOWN -> {
                tracker.onTouchDown(timeMs, x, y)
                false
            }
            MotionEvent.ACTION_MOVE -> {
                tracker.onTouchMove(x, y)
                false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracker.onTouchUp(timeMs, x, y, span)
            else -> false
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) publish()
        return result
    }

    /** The keyboard moved to another field or closed. */
    fun onFieldChanged() {
        tracker.reset()
        telex.end()
        synchronized(swallowed) { swallowed.clear() }
        publish()
    }

    // ---- The mark on the bar ----

    internal fun register(mark: CursorMark) {
        synchronized(marks) {
            marks.removeAll { it.get() == null }
            marks += WeakReference(mark)
        }
        main.post { mark.show(tracker.mode, buzz = false) }
    }

    /** Tells the bars when the mode changed, and checks again later for a mode that ran out. */
    internal fun publish() {
        main.post {
            val mode = tracker.mode
            if (mode != shownMode) {
                val wasOff = shownMode == CursorModeTracker.Mode.OFF
                val nowOff = mode == CursorModeTracker.Mode.OFF
                shownMode = mode
                val live = synchronized(marks) { marks.mapNotNull { it.get() } }
                live.forEachIndexed { index, mark -> mark.show(mode, buzz = index == 0 && wasOff != nowOff) }
            }
            main.removeCallbacks(refresh)
            if (mode != CursorModeTracker.Mode.OFF) main.postDelayed(refresh, REFRESH_MS)
        }
    }

    private const val REFRESH_MS = 1_000L
}
