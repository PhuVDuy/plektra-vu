package rocks.pkb.plektra.cursor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Plektra VU (F0, temporary): a page to measure Unihertz's Cursor assistant with Plektra as the
 * keyboard. Record, try the steps, then copy the log into the chat.
 */
class CursorProbeActivity : ComponentActivity() {

    private lateinit var logView: TextView
    private lateinit var recordButton: Button
    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
        CursorProbe.note("tiêu điểm → ${describe(newFocus)}", SystemClock.uptimeMillis())
    }
    private val refresh = Runnable { showLog() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Khảo sát Cursor assistant (F0)"
        val pad = (16 * resources.displayMetrics.density).toInt()

        val field = EditText(this).apply {
            tag = "ô nhập nhiều dòng"
            setText("Dòng một để thử con trỏ.\nDòng hai ở giữa, dài hơn một chút để thử.\nDòng ba cuối cùng.")
            minLines = 3
        }
        val lineField = EditText(this).apply {
            tag = "ô nhập một dòng"
            isSingleLine = true
            hint = "Ô thứ hai (một dòng)"
        }
        recordButton = Button(this).apply {
            tag = "nút Ghi"
            setOnClickListener { toggleRecording() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(recordButton)
            addView(Button(context).apply {
                tag = "nút Chép"
                text = "Chép log"
                setOnClickListener { copyLog() }
            })
        }
        logView = TextView(this).apply {
            setTextIsSelectable(true)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(context).apply {
                text = "Bấm Ghi, chạm vào ô nhập, rồi làm theo các bước trong nhật ký. Xong bấm Dừng → Chép log và dán vào chat."
            })
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(lineField, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(buttons)
            addView(logView)
        }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        })
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
        CursorProbe.onChange = { logView.removeCallbacks(refresh); logView.postDelayed(refresh, 100) }
        showLog()
    }

    override fun onDestroy() {
        CursorProbe.stop(SystemClock.uptimeMillis())
        CursorProbe.onChange = null
        window.decorView.viewTreeObserver.removeOnGlobalFocusChangeListener(focusListener)
        super.onDestroy()
    }

    /** Keys the keyboard let through to this page. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        CursorProbe.onKey("APP", event.keyCode, event)
        return super.dispatchKeyEvent(event)
    }

    private fun toggleRecording() {
        if (CursorProbe.active) CursorProbe.stop(SystemClock.uptimeMillis())
        else CursorProbe.start(SystemClock.uptimeMillis())
        showLog()
    }

    private fun showLog() {
        recordButton.text = if (CursorProbe.active) "Dừng" else "Ghi"
        logView.text = CursorProbe.text().ifEmpty { "Chưa ghi gì." }
    }

    private fun copyLog() {
        val text = CursorProbe.text()
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Cursor assistant F0", text))
        Toast.makeText(this, "Đã chép ${CursorProbe.count()} dòng", Toast.LENGTH_SHORT).show()
    }

    private fun describe(view: View?): String = when {
        view == null -> "(không có)"
        view.tag is String -> view.tag as String
        else -> view.javaClass.simpleName
    }
}
