package rocks.pkb.plektra.stickers

import android.content.Context
import android.widget.Toast
import androidx.core.content.ContextCompat
import rocks.pkb.plektra.R
import rocks.pkb.plektra.commands.CommandCapability
import rocks.pkb.plektra.commands.CommandExecutionResult
import rocks.pkb.plektra.commands.CommandIcon
import rocks.pkb.plektra.commands.CommandKind
import rocks.pkb.plektra.commands.CommandLaunchSpec
import rocks.pkb.plektra.commands.CommandSourceId
import rocks.pkb.plektra.commands.CommandSurface
import rocks.pkb.plektra.commands.CommandTarget

/**
 * Sticker commands for Plektra's command system, so they can be put on hardware keys like any
 * other command: open/close the strip, pick stickers with keys, send favourite number 1, send the
 * last sticker again.
 *
 * They are listed with Plektra's own commands and run inside the keyboard: from a key assigned in
 * the launcher shortcuts (Sym/Alt + key, also while typing when that is allowed in settings) or in
 * the Ctrl key map.
 */
internal object StickerCommands {

    data class Definition(val commandId: String, val actionId: String, val labelRes: Int, val subtitleRes: Int)

    const val ACTION_TOGGLE_STRIP = "sticker_toggle_strip"
    const val ACTION_PICK_WITH_KEYS = "sticker_pick_with_keys"
    const val ACTION_SEND_FAVORITE_1 = "sticker_send_favorite_1"
    const val ACTION_SEND_AGAIN = "sticker_send_again"

    val definitions = listOf(
        Definition("plektra.sticker.toggle_strip", ACTION_TOGGLE_STRIP,
            R.string.sticker_command_toggle_strip, R.string.sticker_command_toggle_strip_subtitle),
        Definition("plektra.sticker.pick_with_keys", ACTION_PICK_WITH_KEYS,
            R.string.sticker_command_pick_with_keys, R.string.sticker_command_pick_with_keys_subtitle),
        Definition("plektra.sticker.send_favorite_1", ACTION_SEND_FAVORITE_1,
            R.string.sticker_command_send_favorite_1, R.string.sticker_command_send_favorite_1_subtitle),
        Definition("plektra.sticker.send_again", ACTION_SEND_AGAIN,
            R.string.sticker_command_send_again, R.string.sticker_command_send_again_subtitle),
    )

    /** Keys only: the launcher is a separate screen with no chat field behind it. */
    val SURFACES = setOf(CommandSurface.AssignedKey, CommandSurface.NavMode)

    fun handles(actionId: String): Boolean = definitions.any { it.actionId == actionId }

    fun targets(context: Context, source: CommandSourceId): List<CommandTarget> {
        val icon = CommandIcon.DrawableIcon(ContextCompat.getDrawable(context, R.drawable.ic_sticker_24))
        return definitions.map { definition ->
            CommandTarget(
                id = definition.commandId,
                source = source,
                kind = CommandKind.PlektraAction,
                label = context.getString(definition.labelRes),
                subtitle = context.getString(definition.subtitleRes),
                icon = icon,
                launch = CommandLaunchSpec.InternalAction(definition.actionId),
                capabilities = setOf(CommandCapability.RequiresImeContext),
                defaultSurfaces = SURFACES,
                searchTokens = listOf("Sticker", "Plektra"),
            )
        }
    }

    /**
     * Runs a sticker command. Sending reports its own problems (no favourite yet, app takes no
     * picture), so it counts as done; only a keyboard that is not running is a failure.
     */
    fun execute(context: Context, actionId: String): CommandExecutionResult {
        val service = StickerKeyboard.service(context) ?: return failed(context)
        when (actionId) {
            ACTION_TOGGLE_STRIP -> if (!StickerKeyboard.toggle()) return failed(service)
            ACTION_PICK_WITH_KEYS -> if (!StickerKeyboard.togglePicking()) return failed(service)
            ACTION_SEND_FAVORITE_1 -> StickerSender.sendFavorite(service, 0)
            ACTION_SEND_AGAIN -> StickerSender.sendAgain(service)
            else -> return CommandExecutionResult.Failed("Unknown sticker action")
        }
        return CommandExecutionResult.Success
    }

    private fun failed(context: Context): CommandExecutionResult {
        val reason = context.getString(R.string.sticker_keyboard_not_shown)
        Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
        return CommandExecutionResult.Failed(reason)
    }
}
