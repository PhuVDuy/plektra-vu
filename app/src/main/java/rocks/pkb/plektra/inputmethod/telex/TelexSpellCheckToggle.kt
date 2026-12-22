package rocks.pkb.plektra.inputmethod.telex

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.lang.ref.WeakReference
import rocks.pkb.plektra.R
import rocks.pkb.plektra.SettingsManager
import rocks.pkb.plektra.commands.CommandCapability
import rocks.pkb.plektra.commands.CommandExecutionResult
import rocks.pkb.plektra.commands.CommandIcon
import rocks.pkb.plektra.commands.CommandKind
import rocks.pkb.plektra.commands.CommandLaunchSpec
import rocks.pkb.plektra.commands.CommandSourceId
import rocks.pkb.plektra.commands.CommandSurface
import rocks.pkb.plektra.commands.CommandTarget
import rocks.pkb.plektra.data.mappings.KeyMappingLoader
import rocks.pkb.plektra.inputmethod.statusbar.ButtonCreationResult
import rocks.pkb.plektra.inputmethod.statusbar.ButtonState
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonId
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarButtonStyles
import rocks.pkb.plektra.inputmethod.statusbar.StatusBarCallbacks
import rocks.pkb.plektra.inputmethod.statusbar.button.StatusBarButtonFactory

/**
 * Plektra VU (V1): turns the Telex spell check on and off quickly, to switch between teencode
 * and standard text. A command for keys (launcher shortcuts and the Ctrl key map, Ctrl + G by
 * default when G is free) and a keyboard bar button that shows the state.
 */
internal object TelexSpellCheckToggle {

    const val COMMAND_ID = "plektra.telex.toggle_spell_check"
    const val ACTION_ID = "telex_toggle_spell_check"
    /** The bar button's id in the bar button settings. */
    const val BAR_BUTTON = "telex_spell_check"
    val BUTTON_ID = StatusBarButtonId.Custom(BAR_BUTTON)

    private const val KEY_CTRL_G_OFFERED = "vu_ctrl_g_spell_check_offered"

    private val buttons = mutableListOf<WeakReference<TextView>>()
    private val main = Handler(Looper.getMainLooper())

    /** The layout the keyboard loaded last: the button only shows for Telex. */
    @Volatile
    private var layoutName: String? = null

    fun onLayoutLoaded(name: String) {
        layoutName = name
        main.post(::refreshButtons)
    }

    private val telexActive: Boolean get() = VietnameseTelexProcessor.isActiveForLayout(layoutName)

    /** Turns the spell check the other way, says so, and updates the bar buttons. */
    fun toggle(context: Context): Boolean {
        val on = !SettingsManager.isVietnameseTelexSpellCheckEnabled(context)
        SettingsManager.setVietnameseTelexSpellCheckEnabled(context, on)
        Toast.makeText(
            context,
            context.getString(if (on) R.string.vietnamese_telex_spell_check_on else R.string.vietnamese_telex_spell_check_off),
            Toast.LENGTH_SHORT,
        ).show()
        refreshButtons()
        return on
    }

    // ---- Command ----

    fun targets(context: Context, source: CommandSourceId): List<CommandTarget> = listOf(
        CommandTarget(
            id = COMMAND_ID,
            source = source,
            kind = CommandKind.PlektraAction,
            label = context.getString(R.string.vietnamese_telex_spell_check_command),
            subtitle = context.getString(R.string.vietnamese_telex_spell_check_command_subtitle),
            icon = CommandIcon.DrawableIcon(ContextCompat.getDrawable(context, R.drawable.ic_spellcheck_24)),
            launch = CommandLaunchSpec.InternalAction(ACTION_ID),
            capabilities = setOf(CommandCapability.RequiresImeContext),
            defaultSurfaces = setOf(CommandSurface.AssignedKey, CommandSurface.NavMode),
            searchTokens = listOf("Telex", "Spell", "Chính tả", "Teencode", "Plektra"),
        )
    )

    fun execute(context: Context): CommandExecutionResult {
        toggle(context)
        return CommandExecutionResult.Success
    }

    // ---- Ctrl + G ----

    /**
     * Once: puts the command on Ctrl + G when G does nothing in this phone's Ctrl key map (the
     * Plektra default). An assigned G is left alone, and a later change is never undone.
     */
    fun assignCtrlGIfFree(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CTRL_G_OFFERED, false)) return
        if (rocks.pkb.plektra.inputmethod.DirectBootStorage.isLocked(context)) return
        runCatching {
            val mappings = KeyMappingLoader.loadCtrlKeyMappings(context.assets, context)
            if (mappings[KeyEvent.KEYCODE_G] == null) {
                SettingsManager.saveNavModeKeyMappings(
                    context, mappings + (KeyEvent.KEYCODE_G to KeyMappingLoader.CtrlMapping("command", COMMAND_ID)),
                )
            }
            prefs.edit().putBoolean(KEY_CTRL_G_OFFERED, true).apply()
        }
    }

    private const val PREFS = "plektra_vu"

    // ---- Bar button ----

    class ButtonFactory : StatusBarButtonFactory {
        override fun create(context: Context, size: Int, callbacks: StatusBarCallbacks): ButtonCreationResult {
            val button = TextView(context).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                maxLines = 1
                background = StatusBarButtonStyles.createButtonDrawable(size)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    toggle(context)
                }
            }
            buttons.removeAll { it.get() == null }
            buttons += WeakReference(button)
            show(button)
            return ButtonCreationResult(view = button)
        }

        override fun update(view: View, state: ButtonState) = Unit
    }

    private fun refreshButtons() {
        buttons.removeAll { it.get() == null }
        buttons.forEach { ref -> ref.get()?.let(::show) }
    }

    private fun show(button: TextView) {
        val on = SettingsManager.isVietnameseTelexSpellCheckEnabled(button.context)
        button.text = if (on) "Aa✓" else "Aa"
        button.paintFlags = if (on) button.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            else button.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        button.alpha = if (on) 1f else 0.5f
        button.contentDescription = button.context.getString(
            if (on) R.string.vietnamese_telex_spell_check_on else R.string.vietnamese_telex_spell_check_off,
        )
        button.visibility = if (telexActive) View.VISIBLE else View.GONE
    }
}
