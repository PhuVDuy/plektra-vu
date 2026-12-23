package rocks.pkb.plektra.cursor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputConnection
import android.widget.Toast
import java.lang.ref.WeakReference
import java.text.BreakIterator
import rocks.pkb.plektra.R
import rocks.pkb.plektra.SettingsManager
import rocks.pkb.plektra.stickers.StickerKeyboard

/**
 * Plektra VU (F1, F2): the cursor mode of the touch keyboard (design: notes/con-tro-thiet-ke.md).
 * With the source "Plektra" (F2, the default; Unihertz's Cursor assistant is to be turned off) a
 * double tap starts and ends it and Plektra turns the swipes into arrows itself ([CursorSwiper]).
 * With the source "Unihertz" it works alongside the Cursor assistant. In both:
 * - A swipe in cursor mode makes no gesture of Plektra's ([onTouch]), and Titan's swipe key
 *   `404` at its end deletes nothing ([onKeyDown]).
 * - Shift pressed alone turns selecting on and off (F1b: the touch keyboard follows one finger, so
 *   Shift cannot be held while swiping); the cursor does not leave the field at its start or end.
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
    const val KEY_SOURCE = "vu_cursor_source"
    const val SOURCE_PLEKTRA = "plektra"
    const val SOURCE_UNIHERTZ = "unihertz"
    const val KEY_SENSITIVITY = "vu_cursor_sensitivity"
    const val SENSITIVITY_MIN = 50
    const val SENSITIVITY_MAX = 200
    const val SENSITIVITY_STEP = 10
    const val DEFAULT_SENSITIVITY = 100

    internal val tracker = CursorModeTracker()
    internal val telex = TelexFreshWord()
    private val swiper = CursorSwiper()

    /** The touch keyboard was read through the keyboard's window; Shizuku's reading is a second one. */
    @Volatile
    private var windowReads = false
    private var assistantWarnedAt = Long.MIN_VALUE / 2

    /** F2: how many characters are left in the direction [roomKey] of this swipe. */
    private var roomKey = 0
    private var roomLeft = Int.MAX_VALUE

    /** Keys swallowed on the way down, whose release is swallowed too. */
    private val swallowed = mutableSetOf<Int>()
    private val marks = mutableListOf<WeakReference<CursorMark>>()
    private val main = Handler(Looper.getMainLooper())
    private var shownMode = CursorModeTracker.Mode.OFF
    private var shownSelecting = false

    /** F1b: a Shift press kept back until it is clear whether it is pressed alone. */
    private var heldShift: KeyEvent? = null
    private var givingShiftBack = false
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

    /** Who moves the cursor (F2): Plektra, unless Unihertz's Cursor assistant was chosen. */
    internal fun source(context: Context): CursorModeTracker.Source =
        if (SettingsManager.getPreferences(context).getString(KEY_SOURCE, SOURCE_PLEKTRA) == SOURCE_UNIHERTZ) {
            CursorModeTracker.Source.UNIHERTZ
        } else {
            CursorModeTracker.Source.PLEKTRA
        }

    internal fun setSource(context: Context, source: CursorModeTracker.Source) {
        val value = if (source == CursorModeTracker.Source.UNIHERTZ) SOURCE_UNIHERTZ else SOURCE_PLEKTRA
        SettingsManager.getPreferences(context).edit().putString(KEY_SOURCE, value).apply()
        useSource(source)
    }

    internal fun useSource(source: CursorModeTracker.Source) {
        if (tracker.source == source) return
        tracker.reset()
        swiper.cancel()
        tracker.source = source
        publish()
    }

    /** How far a swipe moves the cursor, in percent. */
    fun sensitivity(context: Context): Int = SettingsManager.getPreferences(context)
        .getInt(KEY_SENSITIVITY, DEFAULT_SENSITIVITY).coerceIn(SENSITIVITY_MIN, SENSITIVITY_MAX)

    fun setSensitivity(context: Context, percent: Int) {
        SettingsManager.getPreferences(context).edit()
            .putInt(KEY_SENSITIVITY, percent.coerceIn(SENSITIVITY_MIN, SENSITIVITY_MAX)).apply()
    }

    /** Whether [event] comes from the touch keyboard (where the Cursor assistant's arrows come from). */
    fun fromTouchPad(event: InputEvent?): Boolean =
        event != null && InputDevice.getDevice(event.deviceId)?.name.equals("touchPad", ignoreCase = true)

    /** An arrow of the Cursor assistant: other parts (the sticker strip) leave it to the app. */
    fun isTouchPadArrow(event: KeyEvent?): Boolean = event != null && CursorArrowPolicy.isArrow(event.keyCode) && fromTouchPad(event)

    /**
     * A key on its way down; true when it is swallowed. [onSelect] runs after a Shift + arrow selected,
     * so the keyboard can count Shift as used (it would otherwise capitalise the next letter).
     * [giveShiftBack] presses the Shift that was kept back: another key came while it is held, so it
     * is an ordinary Shift + key.
     */
    fun onKeyDown(
        context: Context,
        keyCode: Int,
        event: KeyEvent?,
        ic: InputConnection?,
        shiftHeld: Boolean,
        ctrlActive: Boolean,
        giveShiftBack: (Int, KeyEvent) -> Unit,
        onSelect: () -> Unit = {},
    ): Boolean {
        if (event == null || givingShiftBack || !enabled(context)) return false
        useSource(source(context))
        tracker.onTimeoutMs = timeoutSeconds(context) * 1000L
        // Only arrows and Titan's swipe keys can be the Cursor assistant's: other keys ask for no device.
        val mayBeFromPad = CursorArrowPolicy.isArrow(keyCode) || CursorArrowPolicy.isTitanSwipeKey(keyCode)
        // Shift has its own use while picking stickers with keys, in the sticker card and the search.
        val shiftTaken = StickerKeyboard.isPicking || StickerKeyboard.keyHandler != null
        val fromPad = mayBeFromPad && fromTouchPad(event)
        val taken = handleKeyDown(
            keyCode, event, fromPad, ic, shiftHeld, !shiftTaken, ctrlActive, giveShiftBack, onSelect,
        )
        if (taken && fromPad && CursorArrowPolicy.isArrow(keyCode) && tracker.source == CursorModeTracker.Source.PLEKTRA) {
            warnAssistantOn(context, event.eventTime)
        }
        return taken
    }

    /** F2: the Cursor assistant still sends arrows although Plektra moves the cursor; now and then. */
    private fun warnAssistantOn(context: Context, timeMs: Long) {
        if (timeMs - assistantWarnedAt < WARN_AGAIN_MS) return
        assistantWarnedAt = timeMs
        main.post { Toast.makeText(context, R.string.cursor_assistant_still_on, Toast.LENGTH_LONG).show() }
    }

    /** A key on its way up; true when its press was swallowed. */
    fun onKeyUp(keyCode: Int, timeMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (!CursorArrowPolicy.isTitanSwipeKey(keyCode) && !CursorArrowPolicy.isArrow(keyCode)) tracker.onKeyUp(timeMs)
        if (heldShift?.keyCode == keyCode) {
            // Pressed and released with no other key: selecting on or off.
            heldShift = null
            tracker.toggleSelecting(timeMs)
            publish()
            return true
        }
        return synchronized(swallowed) { swallowed.remove(keyCode) }
    }

    /**
     * Shift in cursor mode is kept back until another key comes or it is released; true when it is.
     * Its repeats are kept back with it.
     */
    private fun holdShift(keyCode: Int, event: KeyEvent, ic: InputConnection?, shiftSelects: Boolean): Boolean {
        if (heldShift?.keyCode == keyCode) return true
        if (heldShift != null || event.repeatCount > 0) return false
        if (!shiftSelects || ic == null || tracker.mode == CursorModeTracker.Mode.OFF) return false
        heldShift = KeyEvent(event)
        return true
    }

    internal fun handleKeyDown(
        keyCode: Int,
        event: KeyEvent,
        fromPad: Boolean,
        ic: InputConnection?,
        shiftHeld: Boolean,
        shiftSelects: Boolean = true,
        ctrlActive: Boolean = false,
        giveShiftBack: (Int, KeyEvent) -> Unit = { _, _ -> },
        onSelect: () -> Unit = {},
    ): Boolean {
        if (!fromPad) {
            // A key pressed during a touch: the finger is on the keys, not swiping.
            swiper.cancel()
            if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
                tracker.onModifierKey(event.eventTime)
                if (holdShift(keyCode, event, ic, shiftSelects)) return true
            }
            heldShift?.let { shift ->
                heldShift = null
                givingShiftBack = true
                try {
                    giveShiftBack(shift.keyCode, shift)
                } finally {
                    givingShiftBack = false
                }
            }
            if (KeyEvent.isModifierKey(keyCode)) {
                tracker.onModifierKey(event.eventTime)
            } else {
                val wasSelecting = tracker.selecting
                val wasMode = tracker.mode
                val typed = CursorArrowPolicy.types(keyCode) && !ctrlActive && !event.isCtrlPressed && !event.isMetaPressed
                tracker.onHardKey(event.eventTime, typed)
                if (wasSelecting || wasMode != tracker.mode) publish()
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
        // F2: Plektra moves the cursor or the selection itself; these arrows would move it twice.
        if (tracker.source == CursorModeTracker.Source.PLEKTRA || tracker.selecting) {
            if (ic == null) return false
            swallow(keyCode)
            return true
        }
        tracker.onArrow(event.eventTime)
        telex.onCursorMoved()
        publish()
        if (ic == null || (event.repeatCount > 0 && !shiftHeld)) return false
        val hasSelection = !ic.getSelectedText(0).isNullOrEmpty()
        val back = CursorArrowPolicy.goesBack(keyCode)
        val action = CursorArrowPolicy.decide(
            keyCode = keyCode,
            selecting = shiftHeld,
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
                sendShiftArrows(ic, keyCode, 1)
                swallow(keyCode)
                onSelect()
                true
            }
        }
    }

    /**
     * Shift down, [count] arrows with Shift, Shift up: a text view selects from the Shift key it was
     * sent, other editors (web pages, Compose) from the Shift on the arrow. With Shift no focus moves.
     */
    private fun sendShiftArrows(ic: InputConnection, keyCode: Int, count: Int) {
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        ic.sendKeyEvent(ownKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, shift))
        repeat(count) {
            ic.sendKeyEvent(ownKey(KeyEvent.ACTION_DOWN, keyCode, shift))
            ic.sendKeyEvent(ownKey(KeyEvent.ACTION_UP, keyCode, shift))
        }
        ic.sendKeyEvent(ownKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
    }

    /** A key as [android.inputmethodservice.InputMethodService.sendDownUpKeyEvents] makes them. */
    private fun ownKey(action: Int, keyCode: Int, meta: Int): KeyEvent {
        val time = SystemClock.uptimeMillis()
        return KeyEvent(
            time, time, action, keyCode, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
        )
    }

    // ---- F2: Plektra moves the cursor ----

    /** Sends the arrows of [step] to the field, no further than its text goes. */
    private fun moveBy(step: CursorSwiper.Step, ic: InputConnection, timeMs: Long) {
        tracker.onOwnMove(timeMs)
        if (tracker.selecting) {
            sendShiftArrows(ic, step.keyCode, step.count)
            telex.onCursorMoved()
            return
        }
        val count = minOf(step.count, room(ic, step.keyCode))
        if (count <= 0) return
        repeat(count) {
            ic.sendKeyEvent(ownKey(KeyEvent.ACTION_DOWN, step.keyCode, 0))
            ic.sendKeyEvent(ownKey(KeyEvent.ACTION_UP, step.keyCode, 0))
        }
        if (roomLeft != Int.MAX_VALUE && !isVertical(step.keyCode)) roomLeft -= count
        telex.onCursorMoved()
    }

    /**
     * How many arrows [keyCode] can go before one would take the focus out of the field: the characters
     * left that way (up and down: any as long as there is one). The app may not have handled the last
     * arrows yet, so within a swipe the count only goes down by what was sent.
     */
    private fun room(ic: InputConnection, keyCode: Int): Int {
        if (keyCode != roomKey) {
            roomKey = keyCode
            roomLeft = Int.MAX_VALUE
        }
        // With a selection the first arrow only drops it: one at a time until it is gone.
        if (!ic.getSelectedText(0).isNullOrEmpty()) return 1
        val back = CursorArrowPolicy.goesBack(keyCode)
        val read = if (isVertical(keyCode)) 1 else ROOM_READ
        val text = (if (back) ic.getTextBeforeCursor(read, 0) else ic.getTextAfterCursor(read, 0)) ?: return Int.MAX_VALUE
        if (isVertical(keyCode)) return if (text.isEmpty()) 0 else 1
        if (text.length < ROOM_READ) roomLeft = minOf(roomLeft, characters(text))
        return roomLeft
    }

    private fun isVertical(keyCode: Int) = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN

    /** Characters as the cursor steps over them: an emoji or a letter with its marks is one. */
    private fun characters(text: CharSequence): Int {
        val breaks = BreakIterator.getCharacterInstance()
        breaks.setText(text.toString())
        var count = 0
        while (breaks.next() != BreakIterator.DONE) count++
        return count
    }

    private fun swallow(keyCode: Int) {
        synchronized(swallowed) { swallowed += keyCode }
    }

    /**
     * A touch on the touch keyboard, read through the keyboard's window ([viaWindow]) or Shizuku.
     * True when the touch is the cursor's, at the lift at the latest: the caller then makes no
     * gesture of it.
     */
    fun onTouch(
        context: Context, action: Int, x: Float, y: Float, span: Float, timeMs: Long, viaWindow: Boolean,
    ): Boolean {
        if (!enabled(context)) return false
        if (viaWindow) windowReads = true
        // The same touch a second time must not move the cursor twice.
        else if (windowReads) return tracker.ownsTouch || tracker.inCursorSwipe(timeMs)
        useSource(source(context))
        swiper.sensitivity = sensitivity(context) / 100f
        return handleTouch(action, x, y, span, timeMs) { editor(context) }
    }

    /** The text field the keyboard types into; null without one. */
    private fun editor(context: Context): InputConnection? {
        val service = StickerKeyboard.serviceOf(context) ?: return null
        if ((service.currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL) == InputType.TYPE_NULL) return null
        return service.currentInputConnection
    }

    internal fun handleTouch(
        action: Int, x: Float, y: Float, span: Float, timeMs: Long, ic: () -> InputConnection? = { null },
    ): Boolean {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                tracker.onTouchDown(timeMs, x, y)
                startSwipe(timeMs, x, y, span)
                return tracker.ownsTouch
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracker.touching && tracker.mode == CursorModeTracker.Mode.ON) {
                    // The start of the touch was missed: it starts here.
                    tracker.onTouchDown(timeMs, x, y)
                    startSwipe(timeMs, x, y, span)
                }
                tracker.onTouchMove(x, y)
                if (tracker.ownsTouch && tracker.mode != CursorModeTracker.Mode.OFF) {
                    val step = swiper.onMove(timeMs, x, y)
                    if (step != null) ic()?.let { field -> onMain { moveBy(step, field, timeMs) } }
                }
                return tracker.ownsTouch
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swiper.cancel()
                val wasOff = tracker.mode == CursorModeTracker.Mode.OFF
                val mine = tracker.onTouchUp(timeMs, x, y, span, cancelled = action == MotionEvent.ACTION_CANCEL)
                // Plektra moves the cursor only in a text field.
                if (wasOff && tracker.mode == CursorModeTracker.Mode.ON && ic() == null) tracker.reset()
                publish()
                return mine
            }
            else -> return false
        }
    }

    private fun startSwipe(timeMs: Long, x: Float, y: Float, span: Float) {
        roomKey = 0
        roomLeft = Int.MAX_VALUE
        if (tracker.ownsTouch) swiper.onDown(timeMs, x, y, span) else swiper.cancel()
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /** The keyboard moved to another field or closed. */
    fun onFieldChanged() {
        tracker.reset()
        telex.end()
        heldShift = null
        swiper.cancel()
        synchronized(swallowed) { swallowed.clear() }
        publish()
    }

    // ---- The mark on the bar ----

    internal fun register(mark: CursorMark) {
        synchronized(marks) {
            marks.removeAll { it.get() == null }
            marks += WeakReference(mark)
        }
        main.post { mark.show(tracker.mode, tracker.selecting, buzz = false) }
    }

    /** Tells the bars when the mode changed, and checks again later for a mode that ran out. */
    internal fun publish() {
        main.post {
            val mode = tracker.mode
            val selecting = tracker.selecting
            if (mode != shownMode || selecting != shownSelecting) {
                val wasOff = shownMode == CursorModeTracker.Mode.OFF
                val nowOff = mode == CursorModeTracker.Mode.OFF
                val feel = wasOff != nowOff || selecting != shownSelecting
                shownMode = mode
                shownSelecting = selecting
                val live = synchronized(marks) { marks.mapNotNull { it.get() } }
                live.forEachIndexed { index, mark -> mark.show(mode, selecting, buzz = index == 0 && feel) }
            }
            main.removeCallbacks(refresh)
            if (mode != CursorModeTracker.Mode.OFF) main.postDelayed(refresh, REFRESH_MS)
        }
    }

    private const val REFRESH_MS = 1_000L
    private const val WARN_AGAIN_MS = 10 * 60_000L
    private const val ROOM_READ = 64
}
