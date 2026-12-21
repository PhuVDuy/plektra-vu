package rocks.pkb.plektra.stickers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import rocks.pkb.plektra.R

/**
 * Plektra VU: a field that takes any picture a keyboard sends with commitContent and writes down
 * everything about it, to compare what Gboard sends with what Plektra sends.
 */
class StickerLabActivity : ComponentActivity() {

    private lateinit var logView: TextView
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.sticker_lab_title)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val field = LabField(this) { info, flags, opts -> received(info, flags, opts) }.apply {
            hint = getString(R.string.sticker_lab_field_hint)
            minLines = 2
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Button(context).apply {
                text = getString(R.string.sticker_lab_copy)
                setOnClickListener { copyLog() }
            })
            addView(Button(context).apply {
                text = getString(R.string.sticker_lab_clear)
                setOnClickListener {
                    logFile().delete()
                    showLog()
                }
            })
        }
        logView = TextView(this).apply {
            setTextIsSelectable(true)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(context).apply { text = getString(R.string.sticker_lab_intro) })
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(buttons)
            addView(logView)
        }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        })
        showLog()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun received(info: InputContentInfoCompat, flags: Int, opts: Bundle?): Boolean {
        val needsGrant = flags and InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0
        if (needsGrant) {
            try {
                info.requestPermission()
            } catch (e: Exception) {
                append(listOf("=== ${now()} · lỗi xin quyền đọc: ${e.message}"))
                return false
            }
        }
        val header = describeInfo(info, flags, opts)
        worker.execute {
            val lines = header + describeContent(info)
            if (needsGrant) runCatching { info.releasePermission() }
            runOnUiThread { append(lines) }
        }
        return true
    }

    private fun describeInfo(info: InputContentInfoCompat, flags: Int, opts: Bundle?): List<String> {
        val description = info.description
        val uri = info.contentUri
        val lines = mutableListOf(
            "=== ${now()} · bàn phím: ${currentKeyboard()}",
            "ClipDescription MIME: " + (0 until description.mimeTypeCount).joinToString(", ") { description.getMimeType(it) },
            "ClipDescription label: \"${description.label}\"",
            "ClipDescription extras: ${bundleText(description.extras)}",
            "URI: $uri",
            "  authority ${uri.authority} · path ${uri.path}",
            "linkUri: ${info.linkUri ?: "(không có)"}",
            "flags: $flags" + if (flags and InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) " (GRANT_READ_URI_PERMISSION)" else "",
            "opts: ${bundleText(opts)}",
        )
        return lines
    }

    private fun describeContent(info: InputContentInfoCompat): List<String> {
        val uri = info.contentUri
        val lines = mutableListOf<String>()
        runCatching {
            lines += "ContentResolver.getType: ${contentResolver.getType(uri)}"
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val columns = cursor.columnNames.joinToString(", ") { name ->
                        val index = cursor.getColumnIndex(name)
                        "$name=" + runCatching { cursor.getString(index) }.getOrDefault("?")
                    }
                    lines += "Cột ContentResolver: $columns"
                }
            }
        }.onFailure { lines += "Không hỏi được ContentResolver: ${it.message}" }
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            lines += "Không đọc được file: ${e.message}"
            null
        } ?: return lines
        lines += StickerFileInspector.describe(bytes)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) {
            lines += "Không giải mã được điểm ảnh"
        } else {
            lines += "Bitmap: config ${bitmap.config}, hasAlpha ${bitmap.hasAlpha()}, premultiplied ${bitmap.isPremultiplied}, " +
                "colorSpace ${if (Build.VERSION.SDK_INT >= 26) bitmap.colorSpace?.name else "?"}"
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            lines += StickerFileInspector.pixels(pixels, bitmap.width, bitmap.height).lines()
            bitmap.recycle()
        }
        return lines
    }

    private fun bundleText(bundle: android.os.BaseBundle?): String {
        if (bundle == null) return "(null)"
        if (bundle.isEmpty) return "(trống)"
        return bundle.keySet().sorted().joinToString(", ") { key ->
            @Suppress("DEPRECATION")
            val value = bundle.get(key)
            "$key=" + when (value) {
                is ByteArray -> "byte[${value.size}]"
                is Array<*> -> value.joinToString(prefix = "[", postfix = "]")
                is IntArray -> value.joinToString(prefix = "[", postfix = "]")
                else -> value.toString()
            }
        }
    }

    private fun currentKeyboard(): String =
        android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/') ?: "?"

    private fun now() = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())

    private fun logFile() = File(filesDir, LOG_FILE)

    private fun readEntries(): List<String> =
        runCatching { logFile().readText().split(ENTRY_SEPARATOR).filter { it.isNotBlank() } }.getOrDefault(emptyList())

    private fun append(lines: List<String>) {
        val entries = (readEntries() + lines.joinToString("\n")).takeLast(MAX_ENTRIES)
        runCatching { logFile().writeText(entries.joinToString(ENTRY_SEPARATOR)) }
        showLog()
        Toast.makeText(this, getString(R.string.sticker_lab_received), Toast.LENGTH_SHORT).show()
    }

    private fun showLog() {
        val entries = readEntries()
        logView.text = if (entries.isEmpty()) getString(R.string.sticker_lab_empty) else entries.reversed().joinToString("\n\n")
    }

    private fun copyLog() {
        val entries = readEntries()
        if (entries.isEmpty()) return
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Sticker lab", entries.joinToString("\n\n")))
        Toast.makeText(this, getString(R.string.sticker_lab_copied, entries.size), Toast.LENGTH_SHORT).show()
    }

    /** A text field that declares it takes any image through commitContent. */
    private class LabField(
        context: Context,
        private val onContent: (InputContentInfoCompat, Int, Bundle?) -> Boolean,
    ) : EditText(context) {
        init {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
        }

        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(outAttrs) ?: return null
            EditorInfoCompat.setContentMimeTypes(outAttrs, arrayOf("image/*"))
            return InputConnectionCompat.createWrapper(connection, outAttrs) { info, flags, opts ->
                onContent(info, flags, opts)
            }
        }
    }

    companion object {
        private const val LOG_FILE = "sticker-lab-log.txt"
        private const val ENTRY_SEPARATOR = "\n\u001E\n"
        private const val MAX_ENTRIES = 30
    }
}
