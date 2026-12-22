package rocks.pkb.plektra.cursor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import androidx.core.graphics.ColorUtils
import java.lang.ref.WeakReference
import rocks.pkb.plektra.inputmethod.ui.KeyboardThemeColors
import rocks.pkb.plektra.stickers.StickerKeyboard

/**
 * Plektra VU (F1, build 2): shows that Unihertz's Cursor assistant moves the cursor without making
 * the keyboard taller: the bar's border takes a colour and a small "⌖ Con trỏ" label sits over its
 * top right corner, both drawn over the bar (its foreground). Faint while only a double tap hints
 * at the mode; nothing when it is off.
 */
class CursorMark private constructor(private val context: Context) {

    companion object {
        /** A mark for the keyboard's own bars; none elsewhere. */
        fun createFor(context: Context): CursorMark? =
            if (StickerKeyboard.serviceOf(context) == null) null else CursorMark(context)

        private const val CURSOR_COLOR = 0xFF00BCD4.toInt()
        private const val CURSOR_COLOR_ALT = 0xFFE040FB.toInt()

        /** Cyan, or magenta when the theme's accent (the sticker picking colour) is close to cyan. */
        internal fun colorFor(accent: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(accent, hsl)
            val cyan = FloatArray(3)
            ColorUtils.colorToHSL(CURSOR_COLOR, cyan)
            val distance = Math.abs(hsl[0] - cyan[0]).let { minOf(it, 360f - it) }
            return if (hsl[1] > 0.25f && distance < 40f) CURSOR_COLOR_ALT else CURSOR_COLOR
        }
    }

    private var bar = WeakReference<View>(null)
    private val drawable = MarkDrawable(context)

    /** The bar to draw over. */
    fun attach(view: View) {
        bar = WeakReference(view)
        CursorAssist.register(this)
    }

    fun applyTheme(colors: KeyboardThemeColors) {
        drawable.color = colorFor(colors.accent)
        bar.get()?.invalidate()
    }

    internal fun show(mode: CursorModeTracker.Mode, buzz: Boolean) {
        val view = bar.get() ?: return
        when (mode) {
            CursorModeTracker.Mode.OFF -> if (view.foreground === drawable) view.foreground = null
            CursorModeTracker.Mode.MAYBE, CursorModeTracker.Mode.ON -> {
                drawable.sure = mode == CursorModeTracker.Mode.ON
                // The bar may already have a foreground of its own: leave that one alone.
                if (view.foreground == null || view.foreground === drawable) view.foreground = drawable
                drawable.invalidateSelf()
            }
        }
        if (buzz && CursorAssist.hapticEnabled(context)) buzz()
    }

    private fun buzz() {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        runCatching { vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }
    }

    /** The border and the corner label. */
    private class MarkDrawable(context: Context) : Drawable() {
        private val density = context.resources.displayMetrics.density
        private val scaled = context.resources.displayMetrics.scaledDensity
        var color = CURSOR_COLOR
        var sure = true

        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val alpha = if (sure) 0xFF else 0x80
            val stroke = 2f * density
            border.strokeWidth = stroke
            border.color = ColorUtils.setAlphaComponent(color, alpha)
            rect.set(b.left + stroke / 2, b.top + stroke / 2, b.right - stroke / 2, b.bottom - stroke / 2)
            canvas.drawRect(rect, border)

            val label = if (sure) "⌖ Con trỏ" else "⌖ Con trỏ?"
            text.textSize = 11f * scaled
            text.color = if (ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE
            text.alpha = alpha
            val padH = 6f * density
            val padV = 2f * density
            val width = text.measureText(label) + 2 * padH
            val height = text.textSize + 2 * padV
            rect.set(b.right - stroke - width, b.top + stroke, b.right - stroke, b.top + stroke + height)
            pill.color = ColorUtils.setAlphaComponent(color, if (sure) 0xE6 else 0x80)
            canvas.drawRoundRect(rect, height / 2, height / 2, pill)
            val baseline = rect.centerY() - (text.descent() + text.ascent()) / 2
            canvas.drawText(label, rect.centerX(), baseline, text)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
