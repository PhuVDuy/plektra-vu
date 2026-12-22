package rocks.pkb.plektra.cursor

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/**
 * Plektra VU (F0, temporary): writes down what the keyboard sees while Unihertz's Cursor assistant
 * runs: every key the keyboard gets (where from, with which flags), every move of the cursor, and
 * every touch on the touch keyboard, with a note where two quick taps look like a double tap.
 * Only records while [CursorProbeActivity] is recording; costs nothing otherwise.
 */
object CursorProbe {

    @Volatile
    var active = false
        private set

    /** Called on any thread after a line is added. */
    @Volatile
    var onChange: (() -> Unit)? = null

    private const val MAX_LINES = 600
    private const val TAP_MAX_MS = 250L
    private const val TAP_MAX_SHARE = 0.04f
    private const val DOUBLE_TAP_GAP_MS = 350L

    private val lines = ArrayDeque<String>()
    private var startMs = 0L

    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var moves = 0
    private var keyDuringTouch = false
    private var lastTapUpTime = -1L
    private var lastKeyDownTime = -1L

    @Synchronized
    fun start(nowUptimeMs: Long) {
        lines.clear()
        startMs = nowUptimeMs
        downTime = 0L
        lastTapUpTime = -1L
        lastKeyDownTime = -1L
        active = true
        add(nowUptimeMs, "— bắt đầu ghi —")
    }

    @Synchronized
    fun stop(nowUptimeMs: Long) {
        if (!active) return
        add(nowUptimeMs, "— dừng ghi —")
        active = false
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun count(): Int = lines.size

    /** A key that reached the keyboard ([where] = "IME") or the app behind it ([where] = "APP"). */
    fun onKey(where: String, keyCode: Int, event: KeyEvent?) {
        if (!active || event == null) return
        synchronized(this) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                lastKeyDownTime = event.eventTime
                if (downTime > 0L) keyDuringTouch = true
            }
            val device = InputDevice.getDevice(event.deviceId)
            val action = when (event.action) {
                KeyEvent.ACTION_DOWN -> "DOWN"
                KeyEvent.ACTION_UP -> "UP"
                else -> "action${event.action}"
            }
            add(
                event.eventTime,
                "$where phím $action ${KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")}($keyCode) " +
                    "scan=${event.scanCode} dev=${event.deviceId}'${device?.name ?: "?"}'" +
                    (if (device?.isVirtual == true) " ẢO" else "") +
                    " src=0x${event.source.toString(16)} flags=0x${event.flags.toString(16)}${flagNames(event.flags)}" +
                    " meta=0x${event.metaState.toString(16)}" +
                    (if (event.repeatCount > 0) " lặp=${event.repeatCount}" else ""),
            )
        }
    }

    /** The cursor or selection moved in the field the keyboard types into. */
    fun onSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, nowUptimeMs: Long) {
        if (!active) return
        synchronized(this) {
            val sel = if (newStart == newEnd) "$newStart" else "$newStart–$newEnd"
            val old = if (oldStart == oldEnd) "$oldStart" else "$oldStart–$oldEnd"
            add(nowUptimeMs, "con trỏ $old → $sel")
        }
    }

    /** A motion event from the touch keyboard, as the keyboard window gets it. */
    fun onTouch(event: MotionEvent, span: Float) {
        if (!active) return
        synchronized(this) {
            val t = event.eventTime
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downTime = t
                    downX = event.x
                    downY = event.y
                    moves = 0
                    keyDuringTouch = t - lastKeyDownTime in 0..60
                    val gap = if (lastTapUpTime >= 0) " (cách lần nhấc trước ${t - lastTapUpTime} ms)" else ""
                    add(t, "chạm XUỐNG x=${event.x.toInt()} y=${event.y.toInt()} dev=${event.deviceId} src=0x${event.source.toString(16)}$gap")
                }
                MotionEvent.ACTION_MOVE -> moves++
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (downTime == 0L) {
                        add(t, "chạm NHẤC (không thấy lúc xuống)")
                        return
                    }
                    val ms = t - downTime
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val share = if (span > 0f) maxOf(abs(dx), abs(dy)) / span else 1f
                    val isTap = ms <= TAP_MAX_MS && share <= TAP_MAX_SHARE && !keyDuringTouch
                    val kind = when {
                        keyDuringTouch -> "chạm kèm bấm phím"
                        isTap -> "chạm nhẹ"
                        abs(dx) >= abs(dy) -> if (dx < 0) "vuốt TRÁI" else "vuốt PHẢI"
                        else -> if (dy < 0) "vuốt LÊN" else "vuốt XUỐNG"
                    }
                    val cancel = if (event.actionMasked == MotionEvent.ACTION_CANCEL) " (CANCEL)" else ""
                    add(t, "chạm NHẤC$cancel sau $ms ms, dx=${dx.toInt()} dy=${dy.toInt()} ($moves lần di) → $kind")
                    if (isTap) {
                        val upBefore = lastTapUpTime
                        if (upBefore >= 0 && downTime - upBefore in 0..DOUBLE_TAP_GAP_MS) {
                            add(t, "   ⇒ có vẻ là CHẠM ĐÚP (không bấm phím)")
                            lastTapUpTime = -1L
                        } else {
                            lastTapUpTime = t
                        }
                    } else {
                        lastTapUpTime = -1L
                    }
                    downTime = 0L
                }
            }
        }
    }

    /** Free text from the screen, e.g. where the focus went. */
    fun note(text: String, nowUptimeMs: Long) {
        if (!active) return
        synchronized(this) { add(nowUptimeMs, text) }
    }

    private fun add(timeMs: Long, text: String) {
        lines.addLast("+${(timeMs - startMs).coerceAtLeast(0)} ms  $text")
        while (lines.size > MAX_LINES) lines.removeFirst()
        onChange?.invoke()
    }

    private fun flagNames(flags: Int): String {
        val names = buildList {
            if (flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0) add("SOFT_KEYBOARD")
            if (flags and KeyEvent.FLAG_FROM_SYSTEM != 0) add("FROM_SYSTEM")
            if (flags and KeyEvent.FLAG_VIRTUAL_HARD_KEY != 0) add("VIRTUAL_HARD_KEY")
            if (flags and KeyEvent.FLAG_KEEP_TOUCH_MODE != 0) add("KEEP_TOUCH_MODE")
            if (flags and KeyEvent.FLAG_FALLBACK != 0) add("FALLBACK")
            if (flags and KeyEvent.FLAG_CANCELED != 0) add("CANCELED")
        }
        return if (names.isEmpty()) "" else names.joinToString(",", " (", ")")
    }
}
