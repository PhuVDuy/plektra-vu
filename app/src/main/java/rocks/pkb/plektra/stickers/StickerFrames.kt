package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF

/**
 * Frames drawn around a sticker when an app (Messenger) will not keep its transparency, so the
 * background it adds looks designed. Drawn in code; the library picture is never changed.
 */
internal object StickerFrames {

    const val IVORY = 0xFFFAF6EC.toInt()
    const val LACE_BROWN = 0xFFC8B28E.toInt()

    /** Share of the frame's side the sticker takes. */
    private const val SUBJECT_SHARE = 0.76f

    /**
     * "Ngà ren": an ivory square with a scalloped edge like lace or a postage stamp, a thin light
     * brown line along the scallops and a rounded line inside, the sticker in the middle.
     */
    fun ivoryLace(subject: Bitmap, side: Int = 512, background: Int = IVORY, line: Int = LACE_BROWN): Bitmap {
        val frame = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val unit = side / 512f
        val scallop = 9f * unit
        val edge = scallopedSquare(side.toFloat(), scallop)

        canvas.drawPath(edge, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background })
        canvas.drawPath(edge, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = line
            style = Paint.Style.STROKE
            strokeWidth = 2f * unit
        })
        val inset = scallop * 2 + 10f * unit
        canvas.drawRoundRect(
            RectF(inset, inset, side - inset, side - inset), 14f * unit, 14f * unit,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = line
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * unit
            },
        )

        val (left, top, w, h) = StickerFormats.squarePlacement(subject.width, subject.height, (side * SUBJECT_SHARE).toInt())
        val offset = ((side - side * SUBJECT_SHARE) / 2).toInt()
        canvas.drawBitmap(
            subject, null, Rect(offset + left, offset + top, offset + left + w, offset + top + h),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return frame
    }

    /** A square [side] wide whose edges are rows of half circles of radius [radius]. */
    private fun scallopedSquare(side: Float, radius: Float): Path {
        val inner = radius
        val length = side - 2 * inner
        val count = maxOf(1, (length / (2 * radius)).toInt())
        val step = length / count
        val bump = step / 2
        val path = Path().apply { addRect(inner, inner, side - inner, side - inner, Path.Direction.CW) }
        for (i in 0 until count) {
            val along = inner + step * i + bump
            listOf(along to inner, along to side - inner, inner to along, side - inner to along).forEach { (x, y) ->
                path.op(Path().apply { addCircle(x, y, bump, Path.Direction.CW) }, Path.Op.UNION)
            }
        }
        return path
    }
}
