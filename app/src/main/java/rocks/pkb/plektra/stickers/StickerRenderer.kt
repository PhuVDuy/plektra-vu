package rocks.pkb.plektra.stickers

import android.graphics.Bitmap

/**
 * Computes a sticker from its source picture and [StickerEdits], always in the same order:
 * background removal (with the cached mask), crop to what is visible, scale to at most 512 px,
 * colours, frame.
 */
internal object StickerRenderer {

    /** The sticker, or null when nothing is left visible. */
    fun render(source: Bitmap, mask: Bitmap?, edits: StickerEdits): Bitmap? {
        val width = source.width
        val height = source.height
        var pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        if (edits.removeBackground && mask != null) pixels = StickerEffects.applyMask(pixels, maskValues(mask, width, height))

        val bounds = StickerCutout.subjectBounds(pixels, width, height) ?: return null
        val layout = StickerEffects.layout(bounds.width, bounds.height, edits)
        val cut = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val cropped = Bitmap.createBitmap(cut, bounds.left, bounds.top, bounds.width, bounds.height)
        val scaled = Bitmap.createScaledBitmap(cropped, layout.subjectWidth, layout.subjectHeight, true)
        val subject = IntArray(layout.subjectWidth * layout.subjectHeight)
        scaled.getPixels(subject, 0, layout.subjectWidth, 0, 0, layout.subjectWidth, layout.subjectHeight)
        if (scaled !== cropped) scaled.recycle()
        if (cropped !== cut) cropped.recycle()
        cut.recycle()

        val colored = StickerEffects.adjustColors(subject, edits.hue, edits.colorSaturation)
        val placed = IntArray(layout.width * layout.height)
        for (row in 0 until layout.subjectHeight) {
            System.arraycopy(
                colored, row * layout.subjectWidth,
                placed, (row + layout.subjectY) * layout.width + layout.subjectX,
                layout.subjectWidth,
            )
        }
        val framed = StickerEffects.frame(placed, layout.width, layout.height, edits)
        return Bitmap.createBitmap(framed, layout.width, layout.height, Bitmap.Config.ARGB_8888)
    }

    /** The mask's opacity values, at the source's size. */
    private fun maskValues(mask: Bitmap, width: Int, height: Int): IntArray {
        val sized = if (mask.width == width && mask.height == height) mask
            else Bitmap.createScaledBitmap(mask, width, height, true)
        val pixels = IntArray(width * height)
        sized.getPixels(pixels, 0, width, 0, 0, width, height)
        if (sized !== mask) sized.recycle()
        return IntArray(pixels.size) { pixels[it] ushr 24 }
    }

    /** The mask as one byte per pixel (0 removed … 255 kept) at [width]×[height]; all kept when there is none. */
    fun maskBytes(mask: Bitmap?, width: Int, height: Int): ByteArray {
        if (mask == null) return ByteArray(width * height) { 255.toByte() }
        val values = maskValues(mask, width, height)
        return ByteArray(values.size) { values[it].toByte() }
    }

    /** A mask bitmap from one byte per pixel. */
    fun maskFromBytes(bytes: ByteArray, width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(IntArray(bytes.size) { (bytes[it].toInt() and 0xFF) shl 24 }, width, height, Bitmap.Config.ARGB_8888)

    /** A mask (opacity only, black) from ML Kit's foreground bitmap. */
    fun maskFrom(foreground: Bitmap): Bitmap {
        val width = foreground.width
        val height = foreground.height
        val pixels = IntArray(width * height)
        foreground.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) pixels[i] = pixels[i] and 0xFF000000.toInt()
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
