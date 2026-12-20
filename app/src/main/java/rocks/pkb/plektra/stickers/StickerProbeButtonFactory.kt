package rocks.pkb.plektra.stickers

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import rocks.pkb.plektra.R
import rocks.pkb.plektra.inputmethod.statusbar.ButtonCreationResult
import rocks.pkb.plektra.inputmethod.statusbar.ButtonState
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonConfig
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonId
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonPosition
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonStyles
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarCallbacks
import rocks.pkb.plektra.inputmethod.statusbar.button.StatusBarButtonFactory

/**
 * Temporary bar button for the sticker feasibility test (ROADMAP 2.1).
 * Tap: send the sample sticker. Long press: copy the log of what each app accepted.
 */
internal class StickerProbeButtonFactory : StatusBarButtonFactory {

    override fun create(context: Context, size: Int, callbacks: StatusBarCallbacks): ButtonCreationResult {
        val button = ImageView(context).apply {
            setImageResource(R.drawable.ic_sticker_probe_24)
            setColorFilter(Color.WHITE)
            contentDescription = "Sticker thử"
            background = StatusBarButtonStyles.createButtonDrawable(size)
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            isFocusable = true
        }
        button.setOnClickListener {
            button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            inputMethodService(context)?.let(StickerProbe::send)
        }
        button.setOnLongClickListener {
            button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            StickerProbe.copyLog(context)
            true
        }
        return ButtonCreationResult(view = button)
    }

    override fun update(view: View, state: ButtonState) = Unit

    companion object {
        val ID = StatusBarButtonId.Custom("sticker_probe")

        /**
         * The button, first on the left, on the keyboard's own bar only: not in settings
         * previews, where there is no field to send to.
         */
        fun configFor(context: Context): List<StatusBarButtonConfig> =
            if (inputMethodService(context) != null) {
                listOf(StatusBarButtonConfig(ID, StatusBarButtonPosition.LEFT, order = Int.MIN_VALUE))
            } else {
                emptyList()
            }

        /** The bar's views are made with the keyboard service, possibly behind a theme wrapper. */
        private fun inputMethodService(context: Context): InputMethodService? =
            generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<InputMethodService>()
                .firstOrNull()
    }
}
