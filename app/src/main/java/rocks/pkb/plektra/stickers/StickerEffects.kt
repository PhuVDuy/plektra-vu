package rocks.pkb.plektra.stickers

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import rocks.pkb.plektra.stickers.StickerEdits.Shape

/**
 * The pixel steps of [StickerEdits], on ARGB pixels that are not premultiplied (as
 * Bitmap.getPixels gives them): mask, colours, layout of the frame, background shapes.
 */
internal object StickerEffects {

    /** Where the scaled subject sits in the final sticker of [width]×[height]. */
    data class Layout(
        val subjectWidth: Int,
        val subjectHeight: Int,
        val subjectX: Int,
        val subjectY: Int,
        val width: Int,
        val height: Int,
    )

    /** Multiplies each pixel's opacity by the [mask] value (0 = background, 255 = subject). */
    fun applyMask(pixels: IntArray, mask: IntArray): IntArray = IntArray(pixels.size) { i ->
        val alpha = ((pixels[i] ushr 24) * mask[i].coerceIn(0, 255) + 127) / 255
        (alpha shl 24) or (pixels[i] and 0xFFFFFF)
    }

    /**
     * Turns the hue by [hue] degrees, then sets the colour strength: [saturation] % of the way
     * from grey (0 = black and white) to the colour, 100 leaving it, up to 200. Opacity is kept.
     */
    fun adjustColors(pixels: IntArray, hue: Int, saturation: Int): IntArray {
        if (hue % 360 == 0 && saturation == 100) return pixels.copyOf()
        val strength = saturation.coerceIn(0, StickerEdits.MAX_SATURATION) / 100.0
        val hsv = FloatArray(3)
        return IntArray(pixels.size) { i ->
            val color = pixels[i]
            val alpha = color and 0xFF000000.toInt()
            var r = (color shr 16) and 0xFF
            var g = (color shr 8) and 0xFF
            var b = color and 0xFF
            if (hue % 360 != 0) {
                toHsv(r, g, b, hsv)
                if (hsv[1] > 0f) {
                    hsv[0] = ((hsv[0] + hue) % 360f + 360f) % 360f
                    val rgb = fromHsv(hsv[0], hsv[1], hsv[2])
                    r = (rgb shr 16) and 0xFF
                    g = (rgb shr 8) and 0xFF
                    b = rgb and 0xFF
                }
            }
            if (saturation != 100) {
                val grey = 0.299 * r + 0.587 * g + 0.114 * b
                fun mix(channel: Int) = (grey + (channel - grey) * strength).roundToInt().coerceIn(0, 255)
                r = mix(r); g = mix(g); b = mix(b)
            }
            alpha or (r shl 16) or (g shl 8) or b
        }
    }

    /**
     * Sizes the sticker for a subject of [width]×[height]: scaled down (never up) so that the
     * subject, its border and its background fit within [maxSide]. A rounded square background
     * is as wide as the subject's longer side, a round one as its diagonal, plus border and padding.
     */
    fun layout(width: Int, height: Int, edits: StickerEdits, maxSide: Int = StickerImages.MAX_SIDE): Layout {
        val margin = if (edits.frame.outline) edits.outlineWidth + 2 else 0
        if (!edits.frame.background) {
            val room = max(1, maxSide - 2 * margin)
            val scale = min(1.0, room.toDouble() / max(width, height))
            val w = scaled(width, scale)
            val h = scaled(height, scale)
            return Layout(w, h, margin, margin, w + 2 * margin, h + 2 * margin)
        }
        val inset = margin + edits.backgroundPadding.coerceAtLeast(0)
        val room = max(1, maxSide - 2 * inset)
        val extent = if (edits.backgroundShape == Shape.CIRCLE) hypot(width.toDouble(), height.toDouble())
            else max(width, height).toDouble()
        val scale = min(1.0, room / extent)
        val w = scaled(width, scale)
        val h = scaled(height, scale)
        val inner = if (edits.backgroundShape == Shape.CIRCLE) ceil(hypot(w.toDouble(), h.toDouble()) - 1e-9).toInt()
            else max(w, h)
        val side = min(maxSide, inner + 2 * inset)
        return Layout(w, h, (side - w) / 2, (side - h) / 2, side, side)
    }

    private fun scaled(size: Int, scale: Double): Int = max(1, floor(size * scale + 1e-6).toInt())

    /** A background shape filling [width]×[height] in [color], its edge smoothed over one pixel. */
    fun background(width: Int, height: Int, shape: Shape, color: Int): IntArray {
        val cx = width / 2.0
        val cy = height / 2.0
        val alpha = color ushr 24
        val rgb = color and 0xFFFFFF
        val radius = if (shape == Shape.CIRCLE) min(width, height) / 2.0 else ROUNDING * min(width, height)
        return IntArray(width * height) { i ->
            val px = i % width + 0.5 - cx
            val py = i / width + 0.5 - cy
            val distance = if (shape == Shape.CIRCLE) {
                hypot(px, py) - radius
            } else {
                // Signed distance to a rounded rectangle.
                val qx = abs(px) - (cx - radius)
                val qy = abs(py) - (cy - radius)
                hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0) - radius
            }
            val coverage = (0.5 - distance).coerceIn(0.0, 1.0)
            if (coverage <= 0.0) 0 else ((alpha * coverage).roundToInt() shl 24) or rgb
        }
    }

    /** The frame step: border around the subject, then the background shape behind everything. */
    fun frame(pixels: IntArray, width: Int, height: Int, edits: StickerEdits): IntArray {
        var out = pixels
        if (edits.frame.outline) {
            out = StickerCutout.outline(out, width, height, edits.outlineWidth.toFloat(), edits.outlineColor)
        }
        if (edits.frame.background) {
            val shape = background(width, height, edits.backgroundShape, edits.backgroundColor)
            out = IntArray(out.size) { StickerCutout.over(out[it], shape[it]) }
        }
        return out
    }

    /** Corner radius of the rounded square, as a share of its side. */
    private const val ROUNDING = 0.22

    private fun toHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * ((bf - rf) / delta + 2f)
            else -> 60f * ((rf - gf) / delta + 4f)
        }
        out[0] = (h + 360f) % 360f
        out[1] = if (maxC == 0f) 0f else delta / maxC
        out[2] = maxC
    }

    private fun fromHsv(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun byte(value: Float) = ((value + m) * 255f).roundToInt().coerceIn(0, 255)
        return (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}
