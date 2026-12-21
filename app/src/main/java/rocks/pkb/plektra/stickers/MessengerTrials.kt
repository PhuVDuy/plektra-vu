package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * Item 7f: test sends to find how light a PNG must be for Messenger to keep it transparent, how
 * big a padded sticker looks there, and how the lace frame looks. Each set is made from the
 * sticker tapped and sent one picture after another.
 */
internal object MessengerTrials {

    enum class Mode(val id: String, val code: String) {
        /** For a photo sticker with many colours: size ladder, bytes vs pixels, small RGBA, frame. */
        THRESHOLD("7f_threshold", "7f-1"),
        /** For a simple drawn sticker: the subject at 100 / 75 / 55 % of a padded square. */
        SCALE("7f_scale", "7f-2");

        companion object {
            fun fromId(id: String?): Mode? = entries.firstOrNull { it.id == id }
        }
    }

    class Trial(val bytes: ByteArray, val width: Int, val height: Int, val kind: String, val colours: Int, val note: String) {
        fun line(): String =
            "%.1f KB, %d×%d, %s, %s · %s".format(
                bytes.size / 1024f, width, height, kind,
                if (colours > 0) "$colours màu" else "nhiều màu (RGBA)", note,
            )
    }

    val LADDER_KB = listOf(6, 7, 8, 9, 10, 11)
    val SCALES = listOf(100, 75, 55)
    private val SIDES = listOf(256, 224, 192, 160, 128, 96)
    private val COLOURS = listOf(256, 192, 128, 96, 64, 48, 32, 24, 16, 12, 8)
    private const val SCALE_SIDE = 256
    private const val SCALE_LIMIT = 6656 // 6.5 KB, under the lowest threshold seen

    fun build(mode: Mode, sticker: Bitmap): List<Trial> = when (mode) {
        Mode.THRESHOLD -> threshold(sticker)
        Mode.SCALE -> scale(sticker)
    }

    private fun threshold(sticker: Bitmap): List<Trial> {
        val cache = HashMap<Pair<Int, Int>, ByteArray>()
        val scaled = HashMap<Int, Pixels>()
        fun palette(side: Int, colours: Int): ByteArray = cache.getOrPut(side to colours) {
            val pixels = scaled.getOrPut(side) { Pixels.of(sticker, side) }
            PalettePng.encode(pixels.argb, pixels.width, pixels.height, colours)
        }
        fun trial(side: Int, colours: Int, note: String): Trial {
            val bytes = palette(side, colours)
            val pixels = scaled.getValue(side)
            return Trial(bytes, pixels.width, pixels.height, "PNG bảng màu", PalettePng.colourCount(bytes), note)
        }

        val trials = mutableListOf<Trial>()
        LADDER_KB.forEach { kb ->
            val (side, colours) = closest(kb * 1024, SIDES, COLOURS) { side, colours -> palette(side, colours).size }
            trials += trial(side, colours, "thang ~$kb KB")
        }
        listOf(160 to "160 px nhiều màu", 384 to "384 px ít màu").forEach { (side, note) ->
            val colours = closest(8 * 1024, listOf(side), COLOURS) { s, c -> palette(s, c).size }.second
            trials += trial(side, colours, "tách byte/điểm ảnh ~8 KB, $note")
        }
        val rgba = HashMap<Int, ByteArray>()
        val rgbaSides = (384 downTo 64 step 16).toList()
        val rgbaSide = closest(8 * 1024, rgbaSides, listOf(0)) { side, _ ->
            rgba.getOrPut(side) { rgbaPng(sticker, side) }.size
        }.first
        val small = Pixels.of(sticker, rgbaSide)
        trials += Trial(rgba.getValue(rgbaSide), small.width, small.height, "PNG RGBA", 0, "RGBA nhỏ ~8 KB")
        val frame = StickerFrames.ivoryLace(sticker)
        trials += Trial(pngBytes(frame), frame.width, frame.height, "PNG RGBA", 0, "khung Ngà ren")
        frame.recycle()
        return trials
    }

    private fun scale(sticker: Bitmap): List<Trial> = SCALES.map { percent ->
        val square = Bitmap.createBitmap(SCALE_SIDE, SCALE_SIDE, Bitmap.Config.ARGB_8888)
        val inner = (SCALE_SIDE * percent / 100f).toInt()
        val (left, top, w, h) = StickerFormats.squarePlacement(sticker.width, sticker.height, inner)
        val offset = (SCALE_SIDE - inner) / 2
        android.graphics.Canvas(square).drawBitmap(
            sticker, null, android.graphics.Rect(offset + left, offset + top, offset + left + w, offset + top + h),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        val pixels = Pixels.of(square, SCALE_SIDE)
        square.recycle()
        val bytes = COLOURS.asSequence()
            .map { PalettePng.encode(pixels.argb, pixels.width, pixels.height, it) }
            .firstOrNull { it.size <= SCALE_LIMIT }
            ?: PalettePng.encode(pixels.argb, pixels.width, pixels.height, COLOURS.last())
        Trial(bytes, SCALE_SIDE, SCALE_SIDE, "PNG bảng màu", PalettePng.colourCount(bytes), "độ to $percent%")
    }

    /**
     * The (side, colours) whose size is nearest [target]: the first side, from largest, where the
     * fewest colours already reach the target; on that side the closest colour count.
     */
    fun closest(target: Int, sides: List<Int>, colours: List<Int>, size: (Int, Int) -> Int): Pair<Int, Int> {
        var best = sides.first() to colours.first()
        var bestGap = Long.MAX_VALUE
        for (side in sides) {
            for (count in colours) {
                val bytes = size(side, count)
                val gap = kotlin.math.abs(bytes - target).toLong()
                if (gap < bestGap) {
                    bestGap = gap
                    best = side to count
                }
                if (bytes <= target) break // fewer colours only get lighter
            }
            if (size(side, colours.last()) <= target * 11 / 10) break
        }
        return best
    }

    private class Pixels(val argb: IntArray, val width: Int, val height: Int) {
        companion object {
            fun of(bitmap: Bitmap, maxSide: Int): Pixels {
                val (w, h) = StickerImages.fitWithin(bitmap.width, bitmap.height, maxSide)
                val scaled = if (w == bitmap.width && h == bitmap.height) bitmap
                else Bitmap.createScaledBitmap(bitmap, w, h, true)
                val argb = IntArray(w * h)
                scaled.getPixels(argb, 0, w, 0, 0, w, h)
                if (scaled !== bitmap) scaled.recycle()
                return Pixels(argb, w, h)
            }
        }
    }

    private fun rgbaPng(sticker: Bitmap, side: Int): ByteArray {
        val (w, h) = StickerImages.fitWithin(sticker.width, sticker.height, side)
        val scaled = Bitmap.createScaledBitmap(sticker, w, h, true)
        return pngBytes(scaled).also { if (scaled !== sticker) scaled.recycle() }
    }

    private fun pngBytes(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
