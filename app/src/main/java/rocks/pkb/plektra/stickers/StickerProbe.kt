package rocks.pkb.plektra.stickers

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.util.Log
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * Sends a sticker from the temporary bar button (ROADMAP 2.1, then batch A): the first
 * favourite, or a bundled sample while there is none.
 *
 * The picture goes into the focused field with commitContent: an animated sticker as GIF where
 * the app declares image/gif, otherwise as PNG (the first frame for a GIF). When the app takes no
 * picture there, the PNG goes to the clipboard to be pasted instead. Every attempt is shown in a
 * toast, written to logcat (tag [TAG]) and kept in a small log that a long press copies.
 */
internal object StickerProbe {
    const val TAG = "PlektraSticker"
    const val SAMPLE_MIME = "image/png"

    private const val SAMPLE_ASSET = "stickers/sample.png"
    private const val CACHE_DIRECTORY = "stickers"
    private const val LOG_FILE = "sticker-probe-log.txt"
    private const val LOG_LINES = 50

    enum class Outcome(val text: String) {
        COMMITTED("gửi thẳng"),
        COMMITTED_GIF("gửi thẳng GIF"),
        COMMITTED_STILL("app không nhận GIF, gửi khung đầu PNG"),
        REJECTED("app từ chối, đã chép vào clipboard"),
        NOT_DECLARED("không nhận ảnh, đã chép vào clipboard"),
        NO_EDITOR("không có ô đang gõ, đã chép vào clipboard"),
    }

    /** Whether an editor that declares the [accepted] MIME types takes a picture of [mime]. */
    fun accepts(accepted: Array<String>?, mime: String): Boolean =
        accepted.orEmpty().any { mimeMatches(mime, it) }

    private fun mimeMatches(mime: String, pattern: String): Boolean {
        val (type, subtype) = split(mime) ?: return false
        val (patternType, patternSubtype) = split(pattern) ?: return false
        return (patternType == "*" || patternType == type) && (patternSubtype == "*" || patternSubtype == subtype)
    }

    private fun split(mime: String): Pair<String, String>? {
        val parts = mime.trim().lowercase().split('/')
        if (parts.size != 2 || parts.any { it.isEmpty() }) return null
        return parts[0] to parts[1]
    }

    /** One log line: "Zalo (com.zing.zalo): image/png, image/gif → gửi thẳng · GIF: có". */
    fun describe(label: String?, packageName: String?, accepted: Array<String>?, outcome: Outcome): String {
        val app = when {
            packageName == null -> "${label ?: "?"} (?)"
            label == null || label == packageName -> packageName
            else -> "$label ($packageName)"
        }
        val types = accepted.orEmpty().takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "(không khai báo)"
        val gif = if (accepts(accepted, StickerSending.GIF)) "có" else "không"
        return "$app: $types → ${outcome.text} · GIF: $gif"
    }

    fun appendTrimmed(lines: List<String>, entry: String, max: Int): List<String> =
        (lines + entry).takeLast(max)

    /** Sends the first favourite (or the sample) into the field [service] is typing in. */
    fun send(service: InputMethodService) {
        val editor = service.currentInputEditorInfo
        val connection = service.currentInputConnection
        val packageName = editor?.packageName
        val accepted = editor?.contentMimeTypes

        val store = StickerStore(service)
        val sticker = store.load().favoriteStickers().firstOrNull { store.file(it.file).exists() }
        val pngUri: Uri
        val gifUri: Uri?
        try {
            pngUri = if (sticker != null) store.uriFor(sticker.pngFile) else sampleUri(service)
            gifUri = sticker?.takeIf { it.animated }?.let { store.uriFor(it.file) }
        } catch (e: Exception) {
            Log.e(TAG, "Sticker unavailable", e)
            Toast.makeText(service, "Sticker: không lấy được ảnh (${e.message})", Toast.LENGTH_LONG).show()
            return
        }

        val outcome = when {
            editor == null || connection == null -> Outcome.NO_EDITOR
            else -> when (StickerSending.choose(gifUri != null, accepted)) {
                StickerSending.Choice.GIF ->
                    if (commit(connection, gifUri!!, StickerSending.GIF)) Outcome.COMMITTED_GIF else Outcome.REJECTED
                StickerSending.Choice.PNG -> when {
                    !commit(connection, pngUri, StickerSending.PNG) -> Outcome.REJECTED
                    gifUri != null -> Outcome.COMMITTED_STILL
                    else -> Outcome.COMMITTED
                }
                StickerSending.Choice.CLIPBOARD -> Outcome.NOT_DECLARED
            }
        }
        val sent = outcome == Outcome.COMMITTED || outcome == Outcome.COMMITTED_GIF || outcome == Outcome.COMMITTED_STILL
        if (!sent) copyToClipboard(service, pngUri)
        if (sent && sticker != null) runCatching { store.update { it.markSent(sticker.id) } }

        val what = when {
            sticker == null -> " · ảnh mẫu (chưa có Yêu thích)"
            sticker.animated -> " · sticker động"
            else -> ""
        }
        val line = describe(appLabel(service, packageName), packageName, accepted, outcome) + what
        Log.i(TAG, line)
        record(service, line)
        Toast.makeText(service, line, Toast.LENGTH_LONG).show()
    }

    /** Copies every logged attempt to the clipboard as text, to paste into notes. */
    fun copyLog(context: Context) {
        val lines = readLog(context)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (lines.isEmpty()) {
            Toast.makeText(context, "Sticker thử: chưa có lần thử nào", Toast.LENGTH_SHORT).show()
            return
        }
        clipboard?.setPrimaryClip(ClipData.newPlainText("Sticker probe log", lines.joinToString("\n")))
        Toast.makeText(context, "Đã chép nhật ký sticker (${lines.size} dòng)", Toast.LENGTH_SHORT).show()
    }

    private fun commit(connection: InputConnection, uri: Uri, mime: String): Boolean = try {
        val content = InputContentInfo(uri, ClipDescription("Plektra sticker", arrayOf(mime)))
        connection.commitContent(content, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
    } catch (e: Exception) {
        Log.w(TAG, "commitContent failed", e)
        false
    }

    private fun copyToClipboard(context: Context, uri: Uri) {
        try {
            val clip = ClipData(ClipDescription("Plektra sticker", arrayOf(SAMPLE_MIME)), ClipData.Item(uri))
            // Readers get a temporary grant from the clipboard service until the clip changes.
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
        } catch (e: Exception) {
            Log.w(TAG, "Clipboard copy failed", e)
        }
    }

    private fun sampleUri(context: Context): Uri {
        val file = File(File(context.cacheDir, CACHE_DIRECTORY).apply { mkdirs() }, "sample.png")
        if (!file.exists()) {
            context.assets.open(SAMPLE_ASSET).use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun appLabel(context: Context, packageName: String?): String? {
        if (packageName == null) return null
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun logFile(context: Context) = File(context.filesDir, LOG_FILE)

    private fun readLog(context: Context): List<String> =
        runCatching { logFile(context).readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())

    private fun record(context: Context, line: String) {
        runCatching {
            logFile(context).writeText(appendTrimmed(readLog(context), line, LOG_LINES).joinToString("\n") + "\n")
        }
    }
}
