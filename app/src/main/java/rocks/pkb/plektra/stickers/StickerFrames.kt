package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF

/**
 * Frames drawn around a sticker when an app (Messenger) will not keep its transparency, so the
 * background it adds looks designed. Drawn in code at send time; the library picture is never
 * changed.
 */
internal object StickerFrames {

    const val IVORY = 0xFFFAF6EC.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val LACE_BROWN = 0xFFC8B28E.toInt()
    const val AIRMAIL_RED = 0xFFD2312D.toInt()
    const val AIRMAIL_BLUE = 0xFF1F4E9C.toInt()

    enum class Style(
        val id: String,
        val background: Int,
        val line: Int,
        /** Second line colour, or null when the style has one. */
        val line2: Int?,
    ) {
        AIRMAIL("airmail", IVORY, AIRMAIL_RED, AIRMAIL_BLUE),
        LACE("lace", IVORY, LACE_BROWN, null),
        DOTS("dots", IVORY, LACE_BROWN, null),
        DOUBLE("double", IVORY, LACE_BROWN, null),
        POLAROID("polaroid", WHITE, 0xFFD9D9D9.toInt(), null);

        companion object {
            val DEFAULT = AIRMAIL

            fun fromId(id: String?): Style = entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }

    /** A style with the user's colours; null colours take the style's own. */
    data class Spec(val style: Style, val background: Int? = null, val line: Int? = null, val line2: Int? = null) {
        val backgroundColor get() = background ?: style.background
        val lineColor get() = line ?: style.line
        val line2Color get() = line2 ?: style.line2 ?: style.line
    }

    /** Share of the frame's width the sticker takes. */
    private const val SUBJECT_SHARE = 0.72f

    fun render(subject: Bitmap, spec: Spec, side: Int = 512): Bitmap {
        val height = if (spec.style == Style.POLAROID) (side * 1.17f).toInt() else side
        val frame = Bitmap.createBitmap(side, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val unit = side / 512f
        when (spec.style) {
            Style.AIRMAIL -> airmail(canvas, side, unit, spec)
            Style.LACE -> lace(canvas, side, unit, spec)
            Style.DOTS -> dots(canvas, side, unit, spec)
            Style.DOUBLE -> double(canvas, side, unit, spec)
            Style.POLAROID -> polaroid(canvas, side, height, unit, spec)
        }
        val box = (side * SUBJECT_SHARE).toInt()
        val (left, top, w, h) = StickerFormats.squarePlacement(subject.width, subject.height, box)
        val offset = (side - box) / 2
        canvas.drawBitmap(
            subject, null, Rect(offset + left, offset + top, offset + left + w, offset + top + h),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return frame
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    /** Airmail envelope: an ivory card whose edge is a band of red and blue diagonal stripes. */
    private fun airmail(canvas: Canvas, side: Int, unit: Float, spec: Spec) {
        val radius = 12f * unit
        val outer = RectF(0f, 0f, side.toFloat(), side.toFloat())
        canvas.drawRoundRect(outer, radius, radius, fill(spec.backgroundColor))
        val band = 30f * unit
        val ring = Path().apply {
            addRoundRect(outer, radius, radius, Path.Direction.CW)
            op(Path().apply { addRect(band, band, side - band, side - band, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        }
        canvas.save()
        canvas.clipPath(ring)
        canvas.rotate(-45f, side / 2f, side / 2f)
        val stripe = 22f * unit
        val gap = 12f * unit
        val period = 2 * (stripe + gap)
        val reach = side * 1.5f
        var x = -reach
        while (x < reach + side) {
            canvas.drawRect(x, -reach, x + stripe, side + reach, fill(spec.lineColor))
            val blue = x + stripe + gap
            canvas.drawRect(blue, -reach, blue + stripe, side + reach, fill(spec.line2Color))
            x += period
        }
        canvas.restore()
    }

    /** "Ngà ren": a scalloped edge like lace or a postage stamp, a line along it and one inside. */
    private fun lace(canvas: Canvas, side: Int, unit: Float, spec: Spec) {
        val scallop = 9f * unit
        val edge = scallopedSquare(side.toFloat(), scallop)
        canvas.drawPath(edge, fill(spec.backgroundColor))
        canvas.drawPath(edge, stroke(spec.lineColor, 2f * unit))
        val inset = scallop * 2 + 10f * unit
        canvas.drawRoundRect(RectF(inset, inset, side - inset, side - inset), 14f * unit, 14f * unit, stroke(spec.lineColor, 1.5f * unit))
    }

    /** "Ngà chấm": a rounded card with a row of small dots inside its edge. */
    private fun dots(canvas: Canvas, side: Int, unit: Float, spec: Spec) {
        val radius = 24f * unit
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), radius, radius, fill(spec.backgroundColor))
        val inset = 18f * unit
        val dot = 3.2f * unit
        val length = side - 2 * inset
        val count = (length / (14f * unit)).toInt()
        val step = length / count
        val paint = fill(spec.lineColor)
        for (i in 0..count) {
            val along = inset + step * i
            canvas.drawCircle(along, inset, dot, paint)
            canvas.drawCircle(along, side - inset, dot, paint)
            if (i in 1 until count) {
                canvas.drawCircle(inset, along, dot, paint)
                canvas.drawCircle(side - inset, along, dot, paint)
            }
        }
    }

    /** "Viền đôi": a rounded card with two thin parallel lines. */
    private fun double(canvas: Canvas, side: Int, unit: Float, spec: Spec) {
        val radius = 24f * unit
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), radius, radius, fill(spec.backgroundColor))
        listOf(14f, 24f).forEach { inset ->
            val i = inset * unit
            canvas.drawRoundRect(RectF(i, i, side - i, side - i), radius - i / 2, radius - i / 2, stroke(spec.lineColor, 2f * unit))
        }
    }

    /** Polaroid: a white print with a wider margin at the bottom. */
    private fun polaroid(canvas: Canvas, side: Int, height: Int, unit: Float, spec: Spec) {
        val radius = 6f * unit
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), height.toFloat()), radius, radius, fill(spec.backgroundColor))
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), height.toFloat()), radius, radius, stroke(spec.lineColor, 2f * unit))
    }

    /** A square [side] wide whose edges are rows of half circles about [radius] across. */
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
