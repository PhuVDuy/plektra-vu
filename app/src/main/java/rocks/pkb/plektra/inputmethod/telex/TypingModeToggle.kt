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
 * Plektra VU (V1, E0): one key and one keyboard bar button for "standard ↔ free typing", following
 * the language being typed:
 * - Vietnamese Telex: the Telex spell check (standard text ↔ teencode);
 * - another language, when auto-correction is on: auto-correction for that language only. Plektra's
 *   auto-correction switch is shared by every language, so the languages turned off here are kept
 *   in a list of their own, and the shared switch is never changed;
 * - otherwise there is nothing to switch: the button keeps its place, faded, and cannot be pressed.
 * Commands for keys (launcher shortcuts and the Ctrl key map, Ctrl + G by default when G is free).
 */
internal object TypingModeToggle {

    const val COMMAND_ID = "plektra.telex.toggle_spell_check"
    const val ACTION_ID = "telex_toggle_spell_check"
    /** The bar button's id in the bar button settings. */
    const val BAR_BUTTON = "telex_spell_check"
    val BUTTON_ID = StatusBarButtonId.Custom(BAR_BUTTON)

    /** Languages whose auto-correction is turned off here (comma-separated codes), in Plektra's own preferences. */
    const val KEY_AUTO_CORRECT_OFF_LANGUAGES = "vu_auto_correct_off_languages"
    private const val KEY_CTRL_G_OFFERED = "vu_ctrl_g_spell_check_offered"

    private val buttons = mutableListOf<WeakReference<TextView>>()
    private val main = Handler(Looper.getMainLooper())

    /** The layout the keyboard loaded last. */
    @Volatile
    private var layoutName: String? = null

    /** Whether the keyboard types with the Telex layout now. */
    val telexActive: Boolean get() = VietnameseTelexProcessor.isActiveForLayout(layoutName)

    fun onLayoutLoaded(name: String) {
        layoutName = name
        cachedLanguage = null // the input style may have changed with the layout
        main.post(::refreshButtons)
    }

    /** What the key and button switch, and whether it is on now. */
    sealed class Target {
        data class SpellCheck(val on: Boolean) : Target()
        data class AutoCorrect(val language: String, val on: Boolean) : Target()
        object Nothing : Target()
    }

    fun targetFor(
        telexActive: Boolean,
        spellCheck: Boolean,
        autoCorrect: Boolean,
        language: String?,
        offLanguages: Set<String>,
    ): Target = when {
        telexActive -> Target.SpellCheck(spellCheck)
        autoCorrect && !language.isNullOrBlank() -> Target.AutoCorrect(language, language !in offLanguages)
        else -> Target.Nothing
    }

    fun target(context: Context): Target = targetFor(
        telexActive = VietnameseTelexProcessor.isActiveForLayout(layoutName),
        spellCheck = SettingsManager.isVietnameseTelexSpellCheckEnabled(context),
        autoCorrect = SettingsManager.getAutoCorrectEnabled(context),
        language = currentLanguage(context),
        offLanguages = offLanguages(context),
    )

    /** Plektra's auto-correction switch, less the languages turned off here: for the keyboard to use. */
    fun autoCorrectActive(context: Context): Boolean =
        SettingsManager.getAutoCorrectEnabled(context) &&
            currentLanguage(context)?.let { it !in offLanguages(context) } ?: true

    fun offLanguages(context: Context): Set<String> =
        SettingsManager.getPreferences(context).getString(KEY_AUTO_CORRECT_OFF_LANGUAGES, null)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    private fun setOffLanguages(context: Context, languages: Set<String>) {
        SettingsManager.getPreferences(context).edit()
            .putString(KEY_AUTO_CORRECT_OFF_LANGUAGES, languages.sorted().joinToString(",")).apply()
    }

    /** The language of the input style in use ("en", "vi"…), null when unknown. */
    internal var languageOverride: String? = null // tests

    @Volatile
    private var cachedLanguage: String? = null

    fun currentLanguage(context: Context): String? =
        languageOverride ?: cachedLanguage ?: readLanguage(context)?.also { cachedLanguage = it }

    private fun readLanguage(context: Context): String? = runCatching {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        val tag = imm?.currentInputMethodSubtype?.languageTag?.takeIf { it.isNotBlank() }
            ?: imm?.currentInputMethodSubtype?.locale?.replace('_', '-')
        tag?.let { java.util.Locale.forLanguageTag(it).language.lowercase() }?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Switches what [target] names, says so, and updates the bar buttons; the new target. */
    fun toggle(context: Context): Target {
        val result = when (val now = target(context)) {
            is Target.SpellCheck -> {
                SettingsManager.setVietnameseTelexSpellCheckEnabled(context, !now.on)
                Target.SpellCheck(!now.on)
            }
            is Target.AutoCorrect -> {
                val off = offLanguages(context)
                setOffLanguages(context, if (now.on) off + now.language else off - now.language)
                Target.AutoCorrect(now.language, !now.on)
            }
            Target.Nothing -> Target.Nothing
        }
        Toast.makeText(context, message(context, result), Toast.LENGTH_SHORT).show()
        refreshButtons()
        return result
    }

    private fun message(context: Context, target: Target): String = when (target) {
        is Target.SpellCheck -> context.getString(
            if (target.on) R.string.vietnamese_telex_spell_check_on else R.string.vietnamese_telex_spell_check_off,
        )
        is Target.AutoCorrect -> context.getString(
            if (target.on) R.string.typing_mode_auto_correct_on else R.string.typing_mode_auto_correct_off,
            languageName(target.language),
        )
        Target.Nothing -> context.getString(R.string.typing_mode_nothing)
    }

    private fun languageName(code: String): String {
        val locale = java.util.Locale.forLanguageTag(code)
        return locale.getDisplayLanguage(java.util.Locale.getDefault()).replaceFirstChar { it.titlecase() }.ifBlank { code }
    }

    // ---- Command ----

    fun targets(context: Context, source: CommandSourceId): List<CommandTarget> = listOf(
        CommandTarget(
            id = COMMAND_ID,
            source = source,
            kind = CommandKind.PlektraAction,
            label = context.getString(R.string.typing_mode_command),
            subtitle = context.getString(R.string.typing_mode_command_subtitle),
            icon = CommandIcon.DrawableIcon(ContextCompat.getDrawable(context, R.drawable.ic_spellcheck_24)),
            launch = CommandLaunchSpec.InternalAction(ACTION_ID),
            capabilities = setOf(CommandCapability.RequiresImeContext),
            defaultSurfaces = setOf(CommandSurface.AssignedKey, CommandSurface.NavMode),
            searchTokens = listOf("Telex", "Spell", "Chính tả", "Teencode", "Autocorrect", "Sửa tự động", "Gõ chuẩn", "Plektra"),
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
        val target = target(button.context)
        val on = when (target) {
            is Target.SpellCheck -> target.on
            is Target.AutoCorrect -> target.on
            Target.Nothing -> false
        }
        val active = target != Target.Nothing
        button.text = if (on) "Aa✓" else "Aa"
        button.paintFlags = if (on || !active) button.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            else button.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        // Nothing to switch: the button keeps its place, faded, so the bar does not shift.
        button.alpha = when { !active -> 0.25f; on -> 1f; else -> 0.5f }
        button.isEnabled = active
        button.isClickable = active
        button.contentDescription = message(button.context, target)
        button.visibility = View.VISIBLE
    }
}
