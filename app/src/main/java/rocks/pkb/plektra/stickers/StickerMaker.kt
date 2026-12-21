package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * Turns a cut-out subject (or a photo kept whole) into a sticker: cropped close to what is
 * visible, at most 512 px with room for the border, and optionally a white border around it.
 */
internal object StickerMaker {

    /** The sticker, or null when [source] has no visible pixel. */
    fun make(source: Bitmap, outline: Boolean): Bitmap? {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val bounds = StickerCutout.subjectBounds(pixels, width, height) ?: return null

        val padding = if (outline) StickerCutout.OUTLINE_PADDING else 0
        val fit = StickerCutout.fit(bounds.width, bounds.height, padding = padding)
        val cropped = Bitmap.createBitmap(source, bounds.left, bounds.top, bounds.width, bounds.height)
        val scaled = Bitmap.createScaledBitmap(cropped, fit.subjectWidth, fit.subjectHeight, true)
        val sticker = Bitmap.createBitmap(fit.width, fit.height, Bitmap.Config.ARGB_8888)
        Canvas(sticker).drawBitmap(scaled, padding.toFloat(), padding.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        if (scaled !== cropped) scaled.recycle()
        if (cropped !== source) cropped.recycle()
        if (!outline) return sticker

        val placed = IntArray(fit.width * fit.height)
        sticker.getPixels(placed, 0, fit.width, 0, 0, fit.width, fit.height)
        sticker.recycle()
        val bordered = StickerCutout.outline(placed, fit.width, fit.height, StickerCutout.OUTLINE_RADIUS)
        return Bitmap.createBitmap(bordered, fit.width, fit.height, Bitmap.Config.ARGB_8888)
    }
}
