package rocks.pkb.plektra.stickers

import kotlin.math.max
import kotlin.math.roundToInt

/** Picture helpers that need no Android classes. */
internal object StickerImages {
    const val MAX_SIDE = 512

    /** Largest GIF kept after shrinking; larger ones are refused with a message. */
    const val MAX_GIF_BYTES = 2 * 1024 * 1024

    /** Largest picture read at all, to keep memory in check. */
    const val MAX_INPUT_BYTES = 30 * 1024 * 1024

    enum class Format { PNG, GIF, JPEG, WEBP, OTHER }

    /** The format from the first bytes of the file, whatever its name says. */
    fun sniff(head: ByteArray): Format = when {
        head.startsWith(0x89, 'P'.code, 'N'.code, 'G'.code) -> Format.PNG
        head.startsWith('G'.code, 'I'.code, 'F'.code, '8'.code) -> Format.GIF
        head.startsWith(0xFF, 0xD8, 0xFF) -> Format.JPEG
        head.size >= 12 && head.startsWith('R'.code, 'I'.code, 'F'.code, 'F'.code) &&
            String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> Format.WEBP
        else -> Format.OTHER
    }

    /** [width] x [height] shrunk to fit [maxSide], keeping the shape; never enlarged. */
    fun fitWithin(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val scale = maxSide.toDouble() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /** "1,4 MB", "312 KB": sizes shown in the sticker settings. */
    fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024)).replace('.', ',')
        bytes >= 1024 -> "${(bytes + 512) / 1024} KB"
        else -> "$bytes B"
    }

    private fun ByteArray.startsWith(vararg values: Int): Boolean =
        size >= values.size && values.withIndex().all { (i, v) -> (this[i].toInt() and 0xFF) == v }
}

/** What to send for a sticker, given the MIME types the focused app declares. */
internal object StickerSending {
    const val PNG = "image/png"
    const val GIF = "image/gif"

    enum class Choice {
        /** The animated GIF itself. */
        GIF,

        /** The PNG: the picture, or the first frame of an animated sticker. */
        PNG,

        /** Nothing the app takes: the PNG goes to the clipboard. */
        CLIPBOARD,
    }

    fun choose(animated: Boolean, accepted: Array<String>?): Choice = when {
        animated && StickerSender.accepts(accepted, GIF) -> Choice.GIF
        StickerSender.accepts(accepted, PNG) -> Choice.PNG
        else -> Choice.CLIPBOARD
    }
}
