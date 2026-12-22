package rocks.pkb.plektra.cursor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import rocks.pkb.plektra.inputmethod.ui.KeyboardThemeColors
import rocks.pkb.plektra.stickers.StickerKeyboard

/**
 * Plektra VU (F1): a thin band at the top of the keyboard's bar while Unihertz's Cursor assistant
 * moves the cursor (the app's own cursor looks the same in that mode). Faint while only a double tap
 * hints at it, gone when it is off.
 */
class CursorBadgeView private constructor(context: Context) : LinearLayout(context) {

    companion object {
        /** A band for the keyboard's own bars; none elsewhere. */
        fun createFor(context: Context): CursorBadgeView? =
            if (StickerKeyboard.serviceOf(context) == null) null
            else CursorBadgeView(context).also(CursorAssist::register)
    }

    private var accentColor = 0xFFFFC107.toInt()
    private var textColor = Color.WHITE
    private var mode = CursorModeTracker.Mode.OFF

    private val label = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER_VERTICAL
        val h = dp(10f)
        setPadding(h, dp(2f), h, dp(2f))
    }

    init {
        orientation = HORIZONTAL
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(label, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        visibility = GONE
        applyColors()
    }

    fun applyTheme(colors: KeyboardThemeColors) {
        accentColor = colors.accent
        textColor = colors.textAndIcons
        applyColors()
    }

    internal fun show(next: CursorModeTracker.Mode, buzz: Boolean) {
        mode = next
        when (next) {
            CursorModeTracker.Mode.OFF -> visibility = GONE
            CursorModeTracker.Mode.MAYBE -> {
                label.text = "⌖ Con trỏ?"
                alpha = 0.55f
                visibility = VISIBLE
            }
            CursorModeTracker.Mode.ON -> {
                label.text = "⌖ Con trỏ · giữ Shift để bôi đen"
                alpha = 1f
                visibility = VISIBLE
            }
        }
        if (buzz && CursorAssist.hapticEnabled(context)) buzz()
    }

    private fun applyColors() {
        label.setTextColor(textColor)
        val fill = GradientDrawable().apply { setColor(ColorUtils.setAlphaComponent(accentColor, 0x40)) }
        val line = GradientDrawable().apply { setColor(accentColor) }
        background = LayerDrawable(arrayOf(fill, line)).apply {
            // The accent line along the top edge, over the tinted band.
            setLayerHeight(1, dp(2f))
            setLayerGravity(1, Gravity.TOP)
        }
    }

    private fun buzz() {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        runCatching { vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
