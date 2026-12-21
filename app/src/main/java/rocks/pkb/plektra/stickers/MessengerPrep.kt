package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream

/**
 * Items 7e + 7g: the picture sent to an app that flattens transparent stickers onto white unless
 * the PNG is small enough (Messenger). Found by trial (notes/yeu-cau-21-12-2026.md, "Kết quả 7f"):
 * a palette PNG of at most 24 colours and 9.5 KB, about 256 px, stays transparent.
 *
 * A sticker that needs fewer than 16 colours to get there would look poor, so it is sent at
 * full quality in a frame instead, unless the user chose otherwise for that sticker.
 */
internal object MessengerPrep {

    const val SIDE = 256
    const val LIMIT_BYTES = 9728 // 9.5 KB
    /** Colour counts tried, most first; they include the transparent colour, as the 7f log did. */
    val COLOUR_STEPS = listOf(24, 22, 20, 18, 16)
    /** Further steps when the user wants a sticker transparent whatever it costs. */
    val FORCED_COLOUR_STEPS = listOf(14, 12, 10, 8, 6, 4)
    val FORCED_SIDES = listOf(224, 192, 160, 128)
    const val FORCED_SIDE_COLOURS = 8

    const val SCALE_MIN = 40
    const val SCALE_MAX = 100
    const val SCALE_STEP = 5
    const val DEFAULT_SCALE = 55

    const val FRAME_SIDE = 512

    enum class Mode(val id: String) {
        AUTO("auto"),
        TRANSPARENT("transparent"),
        FRAME("frame");

        companion object {
            fun fromId(id: String?): Mode = entries.firstOrNull { it.id == id } ?: AUTO
        }
    }

    enum class Kind { TRANSPARENT, FRAMED }

    class Result(
        val kind: Kind,
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
        /** Palette colours, 0 for a full-colour PNG. */
        val colours: Int,
        /** Why this kind was chosen, for the send log. */
        val reason: String,
    )

    fun scaleOf(percent: Int): Int =
        (Math.round(percent.toFloat() / SCALE_STEP) * SCALE_STEP).coerceIn(SCALE_MIN, SCALE_MAX)

    /**
     * The most colours from [steps] whose palette PNG is at most [LIMIT_BYTES], or null when even
     * the fewest are too heavy. [size] encodes with a colour count and gives the bytes.
     */
    fun mostColoursWithin(steps: List<Int>, size: (Int) -> Int): Int? = steps.firstOrNull { size(it) <= LIMIT_BYTES }

    /** What to do with a sticker at [SIDE] px, from the size of its palette PNG at each colour count. */
    sealed class Decision {
        data class Transparent(val colours: Int, val reason: String) : Decision()
        data class Framed(val reason: String) : Decision()
        /** Chosen transparent by hand, but even the fewest colours are too heavy: make it smaller. */
        object Smaller : Decision()
    }

    fun decide(mode: Mode, size: (Int) -> Int): Decision {
        if (mode == Mode.FRAME) return Decision.Framed("chọn tay: luôn có khung")
        mostColoursWithin(COLOUR_STEPS, size)?.let {
            return Decision.Transparent(it, "≤ ${COLOUR_STEPS.first()} màu và ≤ 9,5 KB")
        }
        if (mode == Mode.AUTO) {
            return Decision.Framed("ảnh nhiều màu: ${COLOUR_STEPS.last()} màu vẫn ${kb(size(COLOUR_STEPS.last()))} > 9,5 KB")
        }
        // Chosen by hand: always transparent, losing colours and then size until it fits.
        mostColoursWithin(FORCED_COLOUR_STEPS, size)?.let {
            return Decision.Transparent(it, "chọn tay: luôn trong suốt, giảm còn $it màu")
        }
        return Decision.Smaller
    }

    fun prepare(sticker: Bitmap, mode: Mode, scalePercent: Int, frame: StickerFrames.Spec): Result {
        if (mode == Mode.FRAME) return framed(sticker, frame, "chọn tay: luôn có khung")
        val padded = padded(sticker, SIDE, scaleOf(scalePercent))
        val cache = HashMap<Int, ByteArray>()
        fun encode(colours: Int) = cache.getOrPut(colours) { PalettePng.encode(padded.argb, SIDE, SIDE, colours) }

        when (val decision = decide(mode) { encode(it).size }) {
            is Decision.Transparent -> return transparent(encode(decision.colours), SIDE, decision.reason)
            is Decision.Framed -> return framed(sticker, frame, decision.reason)
            Decision.Smaller -> Unit
        }
        var lightest = encode(FORCED_COLOUR_STEPS.last()) to SIDE
        for (side in FORCED_SIDES) {
            val small = padded(sticker, side, scaleOf(scalePercent))
            val bytes = PalettePng.encode(small.argb, side, side, FORCED_SIDE_COLOURS)
            if (bytes.size <= LIMIT_BYTES) {
                return transparent(bytes, side, "chọn tay: luôn trong suốt, thu còn $side px, $FORCED_SIDE_COLOURS màu")
            }
            if (bytes.size < lightest.first.size) lightest = bytes to side
        }
        return transparent(lightest.first, lightest.second, "chọn tay: luôn trong suốt, chưa xuống được 9,5 KB, gửi bản nhẹ nhất")
    }

    private fun transparent(bytes: ByteArray, side: Int, reason: String) =
        Result(Kind.TRANSPARENT, bytes, side, side, PalettePng.colourCount(bytes), reason)

    private fun framed(sticker: Bitmap, frame: StickerFrames.Spec, reason: String): Result {
        val picture = StickerFrames.render(sticker, frame, FRAME_SIDE)
        val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return Result(Kind.FRAMED, bytes, picture.width, picture.height, 0, reason).also { picture.recycle() }
    }

    /** Size of the same padded picture as a JPEG on white, logged to compare with the PNG. */
    fun jpegSizeOnWhite(sticker: Bitmap, scalePercent: Int): Int {
        val canvasBitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)
        drawCentred(canvas, sticker, SIDE, scaleOf(scalePercent))
        val bytes = ByteArrayOutputStream().also { canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.size()
        canvasBitmap.recycle()
        return bytes
    }

    private class Pixels(val argb: IntArray)

    private fun padded(sticker: Bitmap, side: Int, scale: Int): Pixels {
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        drawCentred(Canvas(square), sticker, side, scale)
        val argb = IntArray(side * side)
        square.getPixels(argb, 0, side, 0, 0, side, side)
        square.recycle()
        return Pixels(argb)
    }

    private fun drawCentred(canvas: Canvas, sticker: Bitmap, side: Int, scale: Int) {
        val box = maxOf(1, side * scale / 100)
        val (left, top, w, h) = StickerFormats.squarePlacement(sticker.width, sticker.height, box)
        val offset = (side - box) / 2
        canvas.drawBitmap(
            sticker, null, Rect(offset + left, offset + top, offset + left + w, offset + top + h),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
    }

    fun kb(bytes: Int): String = "%.1f KB".format(bytes / 1024f)
}
