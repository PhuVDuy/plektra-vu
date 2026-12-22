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
import java.io.File
import rocks.pkb.plektra.R

/**
 * Sends stickers into the field the keyboard is typing in.
 *
 * The picture goes in with commitContent: an animated sticker as GIF where the app declares
 * image/gif, otherwise as PNG (the first frame for a GIF). When the app takes no picture there,
 * the PNG goes to the clipboard to be pasted instead, and a toast says so. Every attempt is
 * written to logcat (tag [TAG]) and kept in a small log that a long press on the bar button copies.
 */
internal object StickerSender {
    const val TAG = "PlektraSticker"

    private const val LOG_FILE = "sticker-log.txt"
    private const val LOG_LINES = 50

    enum class Outcome(val text: String) {
        COMMITTED("gửi thẳng"),
        COMMITTED_GIF("gửi thẳng GIF"),
        COMMITTED_STILL("app không nhận GIF, gửi khung đầu PNG"),
        REJECTED("app từ chối, đã chép vào clipboard"),
        NOT_DECLARED("không nhận ảnh, đã chép vào clipboard"),
        NO_EDITOR("không có ô đang gõ, đã chép vào clipboard");

        val sent: Boolean get() = this == COMMITTED || this == COMMITTED_GIF || this == COMMITTED_STILL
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

    /** Sends favourite number [index] (0 = the first). */
    fun sendFavorite(service: InputMethodService, index: Int): Boolean {
        val sticker = StickerStore(service).load().favoriteStickers().getOrNull(index)
        if (sticker == null) {
            toast(service, service.getString(R.string.sticker_no_favorite, index + 1))
            return false
        }
        return send(service, sticker)
    }

    /** Sends the sticker sent last again. */
    fun sendAgain(service: InputMethodService): Boolean {
        val catalog = StickerStore(service).load()
        val sticker = catalog.lastSentId?.let(catalog::sticker)
        if (sticker == null) {
            toast(service, service.getString(R.string.sticker_nothing_sent_yet))
            return false
        }
        return send(service, sticker)
    }

    /** Sends [sticker] into the field [service] is typing in; true when the app took it. */
    fun send(service: InputMethodService, sticker: Sticker): Boolean {
        val editor = service.currentInputEditorInfo
        val connection = service.currentInputConnection
        val packageName = editor?.packageName
        val accepted = editor?.contentMimeTypes

        val store = StickerStore(service)
        val catalog = store.load()
        val sendSize = StickerCatalog.SEND_SIZE
        // Plektra VU (7e + 7g): apps that flatten transparency unless the picture is small.
        if (catalog.isLimited(packageName) && editor != null && connection != null &&
            StickerSending.choose(sticker.animated, accepted) == StickerSending.Choice.PNG
        ) {
            return sendToLimitedApp(service, store, catalog, sticker)
        }
        // Plektra VU: the still format chosen for this app, when the app takes it.
        val chosenFormat = catalog.formatFor(packageName)
        val format = if (accepts(accepted, chosenFormat.mime)) chosenFormat else SendFormat.PNG
        val pngUri: Uri
        val gifUri: Uri?
        val pngName: String
        try {
            if (!store.file(sticker.pngFile).exists()) error("thiếu file ${sticker.pngFile}")
            pngName = store.sendFile(sticker.pngFile, sendSize, format)
            pngUri = store.uriFor(pngName)
            gifUri = sticker.takeIf { it.animated }?.let { store.uriFor(store.sendCopy(it.file, sendSize)) }
        } catch (e: Exception) {
            Log.e(TAG, "Sticker unavailable", e)
            toast(service, service.getString(R.string.sticker_unavailable, e.message ?: ""))
            return false
        }

        // A word still being composed would otherwise end up after the picture.
        connection?.finishComposingText()
        val outcome = when {
            editor == null || connection == null -> Outcome.NO_EDITOR
            else -> when (StickerSending.choose(gifUri != null, accepted)) {
                StickerSending.Choice.GIF ->
                    if (commit(connection, gifUri!!, StickerSending.GIF)) Outcome.COMMITTED_GIF else Outcome.REJECTED
                StickerSending.Choice.PNG -> when {
                    !commit(connection, pngUri, format.mime) -> Outcome.REJECTED
                    gifUri != null -> Outcome.COMMITTED_STILL
                    else -> Outcome.COMMITTED
                }
                StickerSending.Choice.CLIPBOARD -> Outcome.NOT_DECLARED
            }
        }
        if (outcome.sent) {
            runCatching { store.update { it.markSent(sticker.id).markSentTo(packageName) } }
        } else {
            copyToClipboard(service, pngUri)
            toast(service, service.getString(R.string.sticker_copied_to_clipboard))
        }

        // What was sent, to tell a file without transparency from an app that adds a background.
        val formatNote = when {
            outcome == Outcome.COMMITTED_GIF -> ""
            format != chosenFormat -> " · app không khai báo ${chosenFormat.mime}, gửi PNG"
            else -> ""
        }
        val line = describe(appLabel(service, packageName), packageName, accepted, outcome) +
            (if (sticker.animated) " · sticker động" else "") +
            (if (outcome == Outcome.COMMITTED_GIF) "" else " · " + pictureNote(store, pngName, format)) + formatNote
        Log.i(TAG, line)
        record(service, line)
        return outcome.sent
    }

    /** "WebP lossless image/webp 384×384, 12 KB, trong suốt: có (41% điểm)". */
    private fun pictureNote(store: StickerStore, name: String, format: SendFormat): String {
        val check = store.checkPicture(name)
        val size = StickerImages.formatSize(store.file(name).length())
        return "${format.label} ${format.mime} " + (check?.let { "${it.width}×${it.height}, $size, trong suốt: " +
            if (it.hasAlpha && it.transparentShare > 0f) "có (${(it.transparentShare * 100).toInt()}% điểm)" else "KHÔNG" }
            ?: "$size, không đọc lại được")
    }

    private const val TEST_GAP_MS = 1200L

    /**
     * Items 7e + 7g: sends the picture made by [MessengerPrep] (small palette PNG, or the sticker
     * in a frame). It is made off the main thread the first time, then committed to the field
     * that is open then, if it is still the same app.
     */
    private fun sendToLimitedApp(service: InputMethodService, store: StickerStore, catalog: StickerCatalog, sticker: Sticker): Boolean {
        val packageName = service.currentInputEditorInfo?.packageName
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val prepared = runCatching { store.messengerFile(sticker, catalog) }
            handler.post {
                val editor = service.currentInputEditorInfo
                val connection = service.currentInputConnection
                val accepted = editor?.contentMimeTypes
                val file = prepared.getOrElse { e ->
                    Log.e(TAG, "Messenger picture failed", e)
                    toast(service, service.getString(R.string.sticker_unavailable, e.message ?: ""))
                    record(service, "${appLabel(service, packageName) ?: packageName}: lỗi chuẩn bị ảnh: ${e.message}")
                    return@post
                }
                val outcome = when {
                    editor == null || connection == null || editor.packageName != packageName -> Outcome.NO_EDITOR
                    else -> {
                        connection.finishComposingText()
                        if (commit(connection, store.uriFor(file.name), StickerSending.PNG)) Outcome.COMMITTED else Outcome.REJECTED
                    }
                }
                if (outcome.sent) {
                    runCatching { store.update { it.markSent(sticker.id).markSentTo(packageName) } }
                } else {
                    copyToClipboard(service, store.uriFor(file.name))
                    toast(service, service.getString(R.string.sticker_copied_to_clipboard))
                }
                val line = describe(appLabel(service, packageName), packageName, accepted, outcome) + " · " + limitedNote(file, catalog)
                Log.i(TAG, line)
                record(service, line)
            }
        }.start()
        return true
    }

    /** "trong suốt, PNG bảng màu 22 màu, 9.1 KB, 256×256, độ to 55% (JPEG đối chiếu 12.3 KB) · lý do …". */
    private fun limitedNote(file: StickerStore.MessengerFile, catalog: StickerCatalog): String = when (file.kind) {
        MessengerPrep.Kind.TRANSPARENT ->
            "trong suốt, PNG bảng màu ${file.colours} màu, ${MessengerPrep.kb(file.bytes.toInt())}, ${file.width}×${file.height}, " +
                "độ to ${catalog.messengerScale}% (JPEG đối chiếu ${MessengerPrep.kb(file.jpegBytes)})"
        MessengerPrep.Kind.FRAMED ->
            "kèm khung ${catalog.frameSpec.style.id}, PNG ${MessengerPrep.kb(file.bytes.toInt())}, ${file.width}×${file.height}"
    } + " · ${file.reason}"

    /** Copies every logged attempt to the clipboard as text, to paste into notes. */
    fun copyLog(context: Context) {
        val lines = readLog(context)
        if (lines.isEmpty()) {
            toast(context, context.getString(R.string.sticker_log_empty))
            return
        }
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Sticker log", lines.joinToString("\n")))
        toast(context, context.getString(R.string.sticker_log_copied, lines.size))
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
            val clip = ClipData(ClipDescription("Plektra sticker", arrayOf(StickerSending.PNG)), ClipData.Item(uri))
            // Readers get a temporary grant from the clipboard service until the clip changes.
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
        } catch (e: Exception) {
            Log.w(TAG, "Clipboard copy failed", e)
        }
    }

    private fun toast(context: Context, text: String) =
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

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
