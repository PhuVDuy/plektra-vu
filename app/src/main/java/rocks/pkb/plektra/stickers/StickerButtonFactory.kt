package rocks.pkb.plektra.stickers

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.Toast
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
 * Bar button for the sticker strip. Tap: open or close the strip. Long press: copy the log of
 * what each app accepted when stickers were sent.
 */
internal class StickerButtonFactory : StatusBarButtonFactory {

    override fun create(context: Context, size: Int, callbacks: StatusBarCallbacks): ButtonCreationResult {
        val button = ImageView(context).apply {
            setImageResource(R.drawable.ic_sticker_24)
            // Highlighted while the strip is open.
            imageTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(OPEN_TINT, Color.WHITE)
            )
            contentDescription = context.getString(R.string.sticker_command_toggle_strip)
            background = StatusBarButtonStyles.createButtonDrawable(size)
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            isFocusable = true
        }
        StickerKeyboard.registerButton(button)
        button.setOnClickListener {
            button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (!StickerKeyboard.toggle()) {
                Toast.makeText(context, R.string.sticker_keyboard_not_shown, Toast.LENGTH_SHORT).show()
            }
        }
        button.setOnLongClickListener {
            button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            StickerSender.copyLog(context)
            true
        }
        return ButtonCreationResult(view = button)
    }

    override fun update(view: View, state: ButtonState) = Unit

    companion object {
        val ID = StatusBarButtonId.Custom("sticker")
        private const val OPEN_TINT = 0xFFFFC107.toInt()

        /**
         * The button, first on the left, on the keyboard's own bar only: not in settings
         * previews, where there is no strip to open.
         */
        fun configFor(context: Context): List<StatusBarButtonConfig> =
            if (StickerKeyboard.serviceOf(context) != null) {
                listOf(StatusBarButtonConfig(ID, StatusBarButtonPosition.LEFT, order = Int.MIN_VALUE))
            } else {
                emptyList()
            }
    }
}
