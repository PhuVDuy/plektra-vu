package rocks.pkb.plektra.stickers

import android.content.Context
import android.view.KeyEvent
import rocks.pkb.plektra.SettingsManager
import rocks.pkb.plektra.data.mappings.KeyMappingLoader

/**
 * Where the sticker commands are assigned to keys, and what else uses the same key. Plektra has
 * two separate tables: launcher shortcuts (a key alone in the launcher, Sym + key elsewhere)
 * and the Ctrl key map (Ctrl + key, Nav mode). The same letter can hold one thing in each.
 */
internal object StickerShortcuts {

    enum class Table { LAUNCHER, CTRL_MAP }

    data class Assignment(
        val definition: StickerCommands.Definition,
        val table: Table,
        val keyCode: Int,
        /** What the same letter does in the other table, when that is not a sticker command. */
        val otherUse: String?,
    ) {
        val keyLabel: String get() = keyName(keyCode)
    }

    fun find(context: Context): List<Assignment> {
        val launcher = runCatching { SettingsManager.getLauncherShortcuts(context) }.getOrDefault(emptyMap())
        val ctrl = runCatching { KeyMappingLoader.loadCtrlKeyMappings(context.assets, context) }.getOrDefault(emptyMap())
        val byId = StickerCommands.definitions.associateBy { it.commandId }
        val found = mutableListOf<Assignment>()
        launcher.forEach { (key, shortcut) ->
            val definition = byId[shortcut.commandId] ?: return@forEach
            val other = ctrl[key]?.takeIf { !(it.type == "command" && it.value in byId) }
            found += Assignment(definition, Table.LAUNCHER, key, other?.let { "${it.type}: ${it.value}" })
        }
        ctrl.forEach { (key, mapping) ->
            if (mapping.type != "command") return@forEach
            val definition = byId[mapping.value] ?: return@forEach
            val other = launcher[key]?.takeIf { it.commandId !in byId }
            found += Assignment(
                definition, Table.CTRL_MAP, key,
                other?.let { it.appName ?: it.commandTitle ?: it.packageName ?: it.type },
            )
        }
        return found.sortedWith(compareBy({ StickerCommands.definitions.indexOf(it.definition) }, { it.table }))
    }

    fun keyName(keyCode: Int): String = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
}
