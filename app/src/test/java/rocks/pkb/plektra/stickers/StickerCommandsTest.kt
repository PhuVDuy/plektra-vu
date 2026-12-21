package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.SettingLinkRegistry
import rocks.pkb.plektra.SettingsDestination
import rocks.pkb.plektra.commands.CommandSurface

class StickerCommandsTest {

    @Test
    fun `four sticker commands with stable ids`() {
        assertEquals(
            listOf(
                "plektra.sticker.toggle_strip", "plektra.sticker.pick_with_keys",
                "plektra.sticker.send_favorite_1", "plektra.sticker.send_again",
            ),
            StickerCommands.definitions.map { it.commandId }
        )
        assertEquals(4, StickerCommands.definitions.map { it.actionId }.toSet().size)
        StickerCommands.definitions.forEach { assertTrue(StickerCommands.handles(it.actionId)) }
        assertFalse(StickerCommands.handles("open_quick_launcher"))
    }

    @Test
    fun `sticker commands can be put on keys, including while typing, but not in the launcher`() {
        assertTrue(CommandSurface.AssignedKey in StickerCommands.SURFACES)
        // The Ctrl key map runs commands inside text fields only when they offer this surface.
        assertTrue(CommandSurface.NavMode in StickerCommands.SURFACES)
        assertFalse(CommandSurface.QuickLauncher in StickerCommands.SURFACES)
    }

    @Test
    fun `the sticker library can be found in the settings search`() {
        val entry = SettingLinkRegistry.byId("customization.stickers")
        assertNotNull(entry)
        assertEquals(SettingsDestination.Customization, entry!!.route.destination)
        assertEquals(null, entry.route.customizationDestination)
    }
}
