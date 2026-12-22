package rocks.pkb.plektra.stickers

import android.content.Context
import android.content.ContextWrapper
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import java.lang.ref.WeakReference
import rocks.pkb.plektra.stickers.StickerStripModel.KeyAction

/**
 * Opens and closes the sticker strip on the keyboard bar. An open strip stays open while typing
 * and after sending; only while picking with keys ([togglePicking], item 5) does it take the
 * hardware keys. The keyboard service calls [onKeyDown] and [onKeyUp] before its own key handling
 * and [onKeyboardHidden] when its window goes away; the bar button and the sticker commands call
 * [toggle]. Each keyboard bar (the input view and the candidates-only bar) has its own strip.
 */
internal object StickerKeyboard {

    private val strips = mutableListOf<WeakReference<StickerStripView>>()
    private val buttons = mutableListOf<WeakReference<View>>()
    private val consumedKeys = mutableSetOf<Int>()

    @Volatile
    var isOpen = false
        internal set // tests

    /**
     * E1/E2: while the sticker card or the search is open on the strip, every key goes to it first
     * (arrows, Enter, Back, and typing into its text field), so nothing reaches the app behind.
     * It returns true for a key it took. Set by the strip, cleared when the card or search closes.
     */
    @Volatile
    var keyHandler: ((keyCode: Int, event: KeyEvent?) -> Boolean)? = null

    /** Q…P send stickers and the strip shows their letters (item 5). */
    @Volatile
    var isPicking = false
        internal set // tests

    /**
     * Setting "Only swipe the strip with the keyboard while picking stickers" (E4d), read from the
     * sticker catalog each time the strip opens.
     */
    @Volatile
    var swipeOnlyWhilePicking = false

    /**
     * Build 5: picking was started with the strip closed, so the shortcut opened it. The shortcut
     * pressed again then closes the strip too; Enter, Back and Esc only stop picking.
     */
    @Volatile
    internal var openedForPicking = false
        internal set // tests

    /** Tests: whether a keyboard bar could show the strip, instead of looking for one on screen. */
    @Volatile
    internal var canShowForTest: Boolean? = null

    /** When the last key went down (uptime ms), to tell typing from swiping (E4c). */
    @Volatile
    internal var lastKeyTimeMs = 0L

    /** The keyboard service behind [context], which may be wrapped for a theme. */
    fun serviceOf(context: Context?): InputMethodService? =
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<InputMethodService>()
            .firstOrNull()

    /** The running keyboard service: [context] itself, or the one that made the strips. */
    fun service(context: Context?): InputMethodService? =
        serviceOf(context) ?: liveStrips().firstNotNullOfOrNull { serviceOf(it.context) }

    fun register(strip: StickerStripView) {
        strips.removeAll { it.get() == null }
        strips += WeakReference(strip)
        if (isOpen) {
            strip.open()
            strip.setPicking(isPicking)
        }
    }

    /** A bar button that shows whether the strip is open. */
    fun registerButton(button: View) {
        buttons.removeAll { it.get() == null }
        buttons += WeakReference(button)
        button.isActivated = isOpen
    }

    /** Opens or closes the strip; false when no keyboard bar is there to show it. */
    fun toggle(): Boolean = if (isOpen) {
        close()
        true
    } else {
        open()
    }

    fun open(): Boolean {
        canShowForTest?.let { canShow ->
            if (canShow) setOpen(true)
            return canShow
        }
        val shown = liveStrips().filter { it.isAttachedToWindow }
        if (shown.isEmpty()) return false
        setOpen(true)
        shown.forEach { it.open() }
        return true
    }

    fun close() {
        if (!isOpen) return
        liveStrips().forEach { it.closeOverlays() }
        keyHandler = null
        setPicking(false)
        setOpen(false)
        liveStrips().forEach { it.close() }
    }

    /**
     * Starts picking stickers with keys, opening the strip if needed, or stops it and goes back to
     * how it was: the strip closes again if this shortcut opened it, else it stays open (build 5).
     * False when no keyboard bar is there to show the strip.
     */
    fun togglePicking(): Boolean {
        if (isPicking) {
            val closeToo = openedForPicking
            setPicking(false)
            if (closeToo) close()
            return true
        }
        val wasOpen = isOpen
        if (!isOpen && !open()) return false
        setPicking(true)
        openedForPicking = !wasOpen
        return true
    }

    /** Enter, Back, Esc while picking: stop picking; the strip stays open (build 5). */
    internal fun stopPicking() = setPicking(false)

    private fun setPicking(picking: Boolean) {
        if (!picking) openedForPicking = false
        isPicking = picking
        liveStrips().forEach { it.setPicking(picking) }
    }

    fun onKeyboardHidden() {
        close()
        consumedKeys.clear()
    }

    /** The app's text field changed: the card and the search let go of the keys. */
    fun onEditorChanged() {
        liveStrips().forEach { it.closeOverlays() }
        keyHandler = null
    }

    /**
     * Handles a key press while the strip is open. [rawKeyCode] is the key as the device sent it,
     * matched again on key up; [keyCode] is the same key after the keyboard's remapping.
     * [modifierHeld] is the keyboard's own Alt/Ctrl/Sym state, which the event may not show.
     */
    fun onKeyDown(
        rawKeyCode: Int,
        keyCode: Int,
        event: KeyEvent?,
        modifierHeld: Boolean,
        shiftOneShot: Boolean = false,
        consumeShiftOneShot: () -> Unit = {},
    ): Boolean {
        // F1: arrows of Unihertz's Cursor assistant move the cursor in the app, not the strip.
        if (rocks.pkb.plektra.cursor.CursorAssist.isTouchPadArrow(event)) return false
        lastKeyTimeMs = event?.eventTime ?: SystemClock.uptimeMillis()
        if (!isOpen) return false
        keyHandler?.let { handler ->
            val repeat = (event?.repeatCount ?: 0) > 0
            if (repeat && rawKeyCode !in consumedKeys) return false
            val taken = handler(keyCode, event) || repeat
            if (taken) {
                consumedKeys += rawKeyCode
                return true
            }
            // Not taken (the card closed for it): the key goes on as if the card had not been open.
        }
        if ((event?.repeatCount ?: 0) > 0) return rawKeyCode in consumedKeys
        if (!isPicking) return false
        val strip = activeStrip()
        if (strip == null) {
            setOpen(false)
            return false
        }
        val chord = modifierHeld || ((event?.metaState ?: 0) and CHORD_META) != 0
        // Shift held, or tapped before the key (a one-shot the user set, not auto-capitalisation).
        val heldShift = event?.isShiftPressed == true
        val shift = heldShift || shiftOneShot
        val action = StickerStripModel.keyAction(keyCode, chord, isPicking, shift, strip.rows)
        if (shiftOneShot && !heldShift && (action is KeyAction.OpenCard || action == KeyAction.CycleRows)) {
            consumeShiftOneShot()
        }
        val consumed = when (action) {
            KeyAction.CycleRows -> { strip.cycleRows(); true }
            is KeyAction.Send -> { strip.sendSlot(action.slot); true }
            is KeyAction.OpenCard -> { strip.openCardForSlot(action.slot); true }
            KeyAction.Search -> { strip.openSearch(); true }
            KeyAction.PreviousTab -> { strip.stepTab(-1); true }
            KeyAction.NextTab -> { strip.stepTab(+1); true }
            KeyAction.ScrollBack -> { strip.scrollPage(-1); true }
            KeyAction.ScrollForward -> { strip.scrollPage(+1); true }
            KeyAction.Leave -> { stopPicking(); true }
            KeyAction.LeaveAndType -> { setPicking(false); false }
            KeyAction.Ignore -> false
        }
        if (consumed) consumedKeys += rawKeyCode
        return consumed
    }

    // ---- E4: swiping on the touch keyboard ----

    private val swipe = StickerSwipe()
    private val main = Handler(Looper.getMainLooper())

    /**
     * A finger position on the Titan 2's touch keyboard ([action] is a MotionEvent action, [span]
     * the pad's width, [timeMs] uptime). Every position is watched; only the lift that ends a
     * sideways, page-turning swipe while the strip is open is used up (true), and the strip turns
     * the page. Everything else returns false, so Plektra's trackpad gestures (swipe up for a
     * suggestion…) work as when the strip is closed. Called on the main thread (keyboard window) or
     * a background one (Shizuku).
     */
    fun onTrackpadMotion(action: Int, x: Float, y: Float, span: Float, timeMs: Long): Boolean {
        val turnsPages = isOpen && keyHandler == null && (!swipeOnlyWhilePicking || isPicking)
        val step = synchronized(swipe) {
            if (!turnsPages) {
                swipe.reset()
                0
            } else {
                swipe.onMotion(action, x, y, span, timeMs, lastKeyTimeMs)
            }
        }
        if (step == 0) return false
        main.post { activeStrip()?.turnPage(step) }
        return true
    }

    /** True when the press of this key went to the strip, so its release must not type. */
    fun onKeyUp(rawKeyCode: Int): Boolean = consumedKeys.remove(rawKeyCode)

    private fun setOpen(open: Boolean) {
        isOpen = open
        buttons.removeAll { it.get() == null }
        buttons.forEach { it.get()?.isActivated = open }
    }

    private fun liveStrips(): List<StickerStripView> {
        strips.removeAll { it.get() == null }
        return strips.mapNotNull { it.get() }
    }

    /** The strip on the bar that is on screen now. */
    private fun activeStrip(): StickerStripView? {
        val attached = liveStrips().filter { it.isAttachedToWindow }
        return attached.firstOrNull { it.isShown } ?: attached.firstOrNull()
    }

    private const val CHORD_META = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_META_ON or
        KeyEvent.META_SYM_ON or KeyEvent.META_FUNCTION_ON
}
