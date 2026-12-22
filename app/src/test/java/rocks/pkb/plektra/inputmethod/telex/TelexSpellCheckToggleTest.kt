package rocks.pkb.plektra.inputmethod.telex

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import rocks.pkb.plektra.SettingsManager
import rocks.pkb.plektra.commands.CommandSourceId
import rocks.pkb.plektra.commands.CommandSurface
import rocks.pkb.plektra.data.mappings.KeyMappingLoader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TelexSpellCheckToggleTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        context.getSharedPreferences("plektra_vu", 0).edit().clear().commit()
        SettingsManager.getNavModeMappingsFile(context).delete()
        SettingsManager.setVietnameseTelexSpellCheckEnabled(context, true)
    }

    private fun ctrlG() = KeyMappingLoader.loadCtrlKeyMappings(context.assets, context)[KeyEvent.KEYCODE_G]

    @Test
    fun `the toggle flips the setting each time`() {
        assertFalse(TelexSpellCheckToggle.toggle(context))
        assertFalse(SettingsManager.isVietnameseTelexSpellCheckEnabled(context))
        assertTrue(TelexSpellCheckToggle.toggle(context))
        assertTrue(SettingsManager.isVietnameseTelexSpellCheckEnabled(context))
    }

    @Test
    fun `ctrl G gets the command when it is free, once`() {
        SettingsManager.initializeNavModeMappingsFile(context)
        assertEquals(null, ctrlG())
        TelexSpellCheckToggle.assignCtrlGIfFree(context)
        assertEquals(KeyMappingLoader.CtrlMapping("command", TelexSpellCheckToggle.COMMAND_ID), ctrlG())
        // The rest of the map is kept.
        assertEquals("copy", KeyMappingLoader.loadCtrlKeyMappings(context.assets, context)[KeyEvent.KEYCODE_C]?.value)

        // Removed by the user later: not put back.
        val without = KeyMappingLoader.loadCtrlKeyMappings(context.assets, context) - KeyEvent.KEYCODE_G
        SettingsManager.saveNavModeKeyMappings(context, without)
        TelexSpellCheckToggle.assignCtrlGIfFree(context)
        assertEquals(null, ctrlG())
    }

    @Test
    fun `an assigned ctrl G is left alone`() {
        SettingsManager.initializeNavModeMappingsFile(context)
        val mine = KeyMappingLoader.CtrlMapping("keycode", "DPAD_UP")
        SettingsManager.saveNavModeKeyMappings(
            context, KeyMappingLoader.loadCtrlKeyMappings(context.assets, context) + (KeyEvent.KEYCODE_G to mine),
        )
        TelexSpellCheckToggle.assignCtrlGIfFree(context)
        assertEquals(mine, ctrlG())
    }

    @Test
    fun `the command can go on keys and the button in the bar settings`() {
        val target = TelexSpellCheckToggle.targets(context, CommandSourceId.Plektra).single()
        assertEquals(TelexSpellCheckToggle.COMMAND_ID, target.id)
        assertTrue(CommandSurface.AssignedKey in target.defaultSurfaces)
        assertTrue(CommandSurface.NavMode in target.defaultSurfaces)
        assertTrue(TelexSpellCheckToggle.BAR_BUTTON in SettingsManager.getAvailableStatusBarButtons())
    }
}
