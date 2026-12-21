package rocks.pkb.plektra.stickers

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel work for stickers made from photos, on ARGB pixels (not premultiplied, as
 * Bitmap.getPixels gives them): find the subject, size the sticker, draw the white border.
 */
internal object StickerCutout {

    /** Border width in pixels of the final (at most 512 px) sticker. */
    const val OUTLINE_RADIUS = 9f
    /** Room around the subject: the border plus a little air. */
    const val OUTLINE_PADDING = 12

    /** Pixels fainter than this are left over from the background. */
    private const val MIN_ALPHA = 24
    /** Pixels at least this opaque count as the subject when drawing the border. */
    private const val SOLID_ALPHA = 128

    /** A rectangle of pixels; right and bottom are exclusive. */
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /** Size of the sticker: the subject scaled to [subjectWidth]×[subjectHeight], with [padding] around it. */
    data class Fit(val subjectWidth: Int, val subjectHeight: Int, val padding: Int) {
        val width: Int get() = subjectWidth + 2 * padding
        val height: Int get() = subjectHeight + 2 * padding
    }

    /** The smallest rectangle holding every visible pixel, or null when there is none. */
    fun subjectBounds(pixels: IntArray, width: Int, height: Int, minAlpha: Int = MIN_ALPHA): Bounds? {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) < minAlpha) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        return if (right < 0) null else Bounds(left, top, right + 1, bottom + 1)
    }

    /** Scales a subject down (never up) so that it and its [padding] fit within [maxSide]. */
    fun fit(subjectWidth: Int, subjectHeight: Int, maxSide: Int = StickerImages.MAX_SIDE, padding: Int): Fit {
        val room = (maxSide - 2 * padding).coerceAtLeast(1)
        val scale = min(1.0, room.toDouble() / max(subjectWidth, subjectHeight))
        return Fit(
            subjectWidth = (subjectWidth * scale).roundToInt().coerceIn(1, room),
            subjectHeight = (subjectHeight * scale).roundToInt().coerceIn(1, room),
            padding = padding,
        )
    }

    /**
     * Draws a border of [radius] pixels in [color] around the subject, behind it: the subject's
     * soft edges then blend onto the border instead of onto whatever the chat shows behind.
     * The border's own edge is smoothed over one pixel.
     */
    fun outline(pixels: IntArray, width: Int, height: Int, radius: Float, color: Int = 0xFFFFFFFF.toInt()): IntArray {
        if (radius <= 0f) return pixels.copyOf()
        val distance = distanceToSubject(pixels, width, height)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val coverage = (radius + 0.5f - sqrt(distance[i].toFloat())).coerceIn(0f, 1f)
            val border = if (coverage <= 0f) 0 else ((coverage * 255f).roundToInt() shl 24) or (color and 0xFFFFFF)
            out[i] = over(pixels[i], border)
        }
        return out
    }

    /** [top] drawn over [bottom], both not premultiplied. */
    private fun over(top: Int, bottom: Int): Int {
        val ta = top ushr 24
        if (ta == 255) return top
        val ba = bottom ushr 24
        if (ta == 0) return bottom
        if (ba == 0) return top
        val t = ta / 255f
        val b = ba / 255f * (1f - t)
        val a = t + b
        fun channel(shift: Int): Int {
            val tc = (top shr shift) and 0xFF
            val bc = (bottom shr shift) and 0xFF
            return ((tc * t + bc * b) / a).roundToInt().coerceIn(0, 255)
        }
        return ((a * 255f).roundToInt() shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /**
     * Squared Euclidean distance from every pixel to the nearest solid subject pixel
     * (Felzenszwalb and Huttenlocher's two-pass transform, linear in the number of pixels).
     */
    private fun distanceToSubject(pixels: IntArray, width: Int, height: Int): DoubleArray {
        val far = 1e20
        val grid = DoubleArray(pixels.size) { if ((pixels[it] ushr 24) >= SOLID_ALPHA) 0.0 else far }
        val longest = max(width, height)
        val line = DoubleArray(longest)
        val result = DoubleArray(longest)
        val v = IntArray(longest)
        val z = DoubleArray(longest + 1)
        for (x in 0 until width) {
            for (y in 0 until height) line[y] = grid[y * width + x]
            transform(line, height, result, v, z)
            for (y in 0 until height) grid[y * width + x] = result[y]
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) line[x] = grid[row + x]
            transform(line, width, result, v, z)
            for (x in 0 until width) grid[row + x] = result[x]
        }
        return grid
    }

    /** One-dimensional squared distance transform of the first [n] values of [f]. */
    private fun transform(f: DoubleArray, n: Int, d: DoubleArray, v: IntArray, z: DoubleArray) {
        var k = 0
        v[0] = 0
        z[0] = Double.NEGATIVE_INFINITY
        z[1] = Double.POSITIVE_INFINITY
        for (q in 1 until n) {
            var s: Double
            while (true) {
                val p = v[k]
                s = ((f[q] + q.toDouble() * q) - (f[p] + p.toDouble() * p)) / (2.0 * q - 2.0 * p)
                if (s <= z[k] && k > 0) k-- else break
            }
            if (s <= z[k]) {
                // k == 0 and the new parabola is lower everywhere.
                v[0] = q
                z[0] = Double.NEGATIVE_INFINITY
                z[1] = Double.POSITIVE_INFINITY
                continue
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = Double.POSITIVE_INFINITY
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val p = v[k]
            d[q] = (q - p).toDouble() * (q - p) + f[p]
        }
    }
}
