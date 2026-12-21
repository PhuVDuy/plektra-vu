package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.os.Build
import java.io.ByteArrayOutputStream

/**
 * The picture formats a still sticker can be sent in. Some apps treat a PNG from the keyboard as
 * a photo and flatten its transparency; another format may come through as a sticker.
 */
internal enum class SendFormat(
    val id: String,
    val mime: String,
    val extension: String,
    val label: String,
    /** Sent on a transparent 512 × 512 square with the sticker fitted in the middle. */
    val square: Boolean = false,
) {
    PNG("png", "image/png", "png", "PNG"),
    WEBP_LOSSLESS("webp_lossless", "image/webp", "webp", "WebP lossless"),
    WEBP_LOSSY("webp_lossy", "image/webp", "q.webp", "WebP nén"),
    GIF_STILL("gif_still", "image/gif", "1.gif", "GIF 1 khung"),
    PNG_SQUARE("png_square", "image/png", "sq.png", "PNG vuông 512", square = true),
    WEBP_SQUARE("webp_square", "image/webp", "sq.webp", "WebP lossless vuông 512", square = true);

    companion object {
        val DEFAULT = PNG

        fun fromId(id: String?): SendFormat = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * Item 7d: one change at a time towards what Gboard sends, to find which one keeps a sticker
 * transparent in Messenger. Sent by the test switch in sticker settings.
 */
internal enum class TestVariant(
    val code: String,
    val palette: Boolean,
    val stickerFlag: Boolean,
    val square: Boolean = false,
    val stickerPath: Boolean = false,
) {
    A("A", palette = false, stickerFlag = true),
    B("B", palette = true, stickerFlag = false),
    C("C", palette = true, stickerFlag = true),
    D("D", palette = true, stickerFlag = true, square = true),
    E("E", palette = false, stickerFlag = true, stickerPath = true);

    val fileLabel: String
        get() = (if (palette) "PNG bảng màu" else "PNG RGBA") + if (square) " vuông 512" else ""
}

internal object StickerFormats {

    /** The extra Gboard puts on stickers (not on GIFs) in the ClipDescription. */
    const val IS_STICKER_EXTRA = "com.google.android.inputmethod.content.IS_STICKER"

    /** "Hình dán: mèo, vui", or "Hình dán Plektra" for a sticker without tags. */
    fun stickerLabel(tags: List<String>): String =
        if (tags.isEmpty()) "Hình dán Plektra" else "Hình dán: " + tags.joinToString(", ")

    const val SQUARE_SIDE = 512

    /** Where a [width] × [height] picture goes on a [side] square: left, top, width, height. */
    fun squarePlacement(width: Int, height: Int, side: Int = SQUARE_SIDE): IntArray {
        val (w, h) = if (width >= height) side to maxOf(1, Math.round(height * side.toFloat() / width))
        else maxOf(1, Math.round(width * side.toFloat() / height)) to side
        return intArrayOf((side - w) / 2, (side - h) / 2, w, h)
    }

    /** [bitmap] fitted into a transparent [SQUARE_SIDE] square, in the middle. */
    fun squared(bitmap: Bitmap): Bitmap {
        val (left, top, w, h) = squarePlacement(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(SQUARE_SIDE, SQUARE_SIDE, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(square).drawBitmap(
            bitmap, null, android.graphics.Rect(left, top, left + w, top + h),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        return square
    }

    /** [bitmap] encoded as [format]. */
    @Suppress("DEPRECATION")
    fun encode(bitmap: Bitmap, format: SendFormat): ByteArray = when (format) {
        SendFormat.GIF_STILL -> {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            StillGif.encode(pixels, bitmap.width, bitmap.height)
        }
        else -> ByteArrayOutputStream().also { out ->
            val (compress, quality) = when (format) {
                SendFormat.PNG, SendFormat.PNG_SQUARE -> Bitmap.CompressFormat.PNG to 100
                SendFormat.WEBP_LOSSLESS, SendFormat.WEBP_SQUARE ->
                    (if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP) to 100
                else ->
                    (if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP) to 90
            }
            bitmap.compress(compress, quality, out)
        }.toByteArray()
    }
}

/**
 * A one-frame GIF with a transparent background: pixels under half opacity become the
 * transparent colour, the rest are reduced to at most 255 colours (the most frequent ones
 * at 5 bits per channel, each pixel taking the nearest).
 */
internal object StillGif {
    private const val TRANSPARENT = 255

    fun encode(argb: IntArray, width: Int, height: Int): ByteArray {
        require(argb.size == width * height)
        val palette = palette(argb)
        val nearest = IntArray(1 shl 15) { -1 }
        val indices = ByteArray(argb.size) { i ->
            val pixel = argb[i]
            if ((pixel ushr 24) < 128) return@ByteArray TRANSPARENT.toByte()
            val key = reduced(pixel)
            var index = nearest[key]
            if (index < 0) {
                index = closest(palette, pixel)
                nearest[key] = index
            }
            index.toByte()
        }

        val out = ByteArrayOutputStream(argb.size / 2)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        u16(out, width)
        u16(out, height)
        out.write(0xF7) // global colour table, 256 entries
        out.write(TRANSPARENT) // background colour index
        out.write(0)
        for (i in 0 until 256) {
            val colour = palette.getOrElse(i) { 0 }
            out.write((colour shr 16) and 0xFF)
            out.write((colour shr 8) and 0xFF)
            out.write(colour and 0xFF)
        }
        // Graphic control extension: transparent index, restore to background.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x09, 0, 0, TRANSPARENT.toByte(), 0))
        out.write(0x2C)
        u16(out, 0)
        u16(out, 0)
        u16(out, width)
        u16(out, height)
        out.write(0)
        out.write(8)
        val data = GifScaler.Lzw.encode(indices, 8)
        var pos = 0
        while (pos < data.size) {
            val length = minOf(255, data.size - pos)
            out.write(length)
            out.write(data, pos, length)
            pos += length
        }
        out.write(0)
        out.write(0x3B)
        return out.toByteArray()
    }

    /** Up to 255 RGB colours, most frequent first. */
    internal fun palette(argb: IntArray): List<Int> {
        val counts = IntArray(1 shl 15)
        for (pixel in argb) if ((pixel ushr 24) >= 128) counts[reduced(pixel)]++
        return counts.indices.filter { counts[it] > 0 }
            .sortedByDescending { counts[it] }
            .take(255)
            .map { key ->
                val r = (key shr 10) and 31
                val g = (key shr 5) and 31
                val b = key and 31
                ((r shl 3) or (r shr 2)) shl 16 or (((g shl 3) or (g shr 2)) shl 8) or ((b shl 3) or (b shr 2))
            }
            .ifEmpty { listOf(0) }
    }

    private fun reduced(pixel: Int): Int =
        (((pixel shr 19) and 31) shl 10) or (((pixel shr 11) and 31) shl 5) or ((pixel shr 3) and 31)

    private fun closest(palette: List<Int>, pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        var best = 0
        var bestDistance = Int.MAX_VALUE
        palette.forEachIndexed { i, colour ->
            val dr = r - ((colour shr 16) and 0xFF)
            val dg = g - ((colour shr 8) and 0xFF)
            val db = b - (colour and 0xFF)
            val distance = dr * dr + dg * dg + db * db
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
            }
        }
        return best
    }

    private fun u16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }
}
