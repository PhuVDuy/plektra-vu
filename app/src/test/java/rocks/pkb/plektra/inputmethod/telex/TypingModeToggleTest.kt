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
class TypingModeToggleTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        context.getSharedPreferences("plektra_vu", 0).edit().clear().commit()
        SettingsManager.getNavModeMappingsFile(context).delete()
        SettingsManager.setVietnameseTelexSpellCheckEnabled(context, true)
        SettingsManager.getPreferences(context).edit().remove(TypingModeToggle.KEY_AUTO_CORRECT_OFF_LANGUAGES).commit()
    }

    @org.junit.After
    fun tearDown() {
        TypingModeToggle.languageOverride = null
    }

    private fun ctrlG() = KeyMappingLoader.loadCtrlKeyMappings(context.assets, context)[KeyEvent.KEYCODE_G]

    @Test
    fun `with Telex the toggle flips the spell check each time`() {
        TypingModeToggle.onLayoutLoaded(VietnameseTelexProcessor.VIETNAMESE_TELEX_LAYOUT_ID)
        TypingModeToggle.languageOverride = "vi"
        assertEquals(TypingModeToggle.Target.SpellCheck(false), TypingModeToggle.toggle(context))
        assertFalse(SettingsManager.isVietnameseTelexSpellCheckEnabled(context))
        assertEquals(TypingModeToggle.Target.SpellCheck(true), TypingModeToggle.toggle(context))
        assertTrue(SettingsManager.isVietnameseTelexSpellCheckEnabled(context))
        assertTrue(TypingModeToggle.offLanguages(context).isEmpty())
    }

    @Test
    fun `in English the toggle turns auto-correction off for English only`() {
        SettingsManager.setAutoCorrectEnabled(context, true)
        TypingModeToggle.onLayoutLoaded("qwerty")
        TypingModeToggle.languageOverride = "en"
        assertEquals(TypingModeToggle.Target.AutoCorrect("en", false), TypingModeToggle.toggle(context))
        assertFalse(TypingModeToggle.autoCorrectActive(context))
        // The shared switch and the spell check stay as they were.
        assertTrue(SettingsManager.getAutoCorrectEnabled(context))
        assertTrue(SettingsManager.isVietnameseTelexSpellCheckEnabled(context))
        // Another language still corrects.
        TypingModeToggle.languageOverride = "it"
        assertTrue(TypingModeToggle.autoCorrectActive(context))
        TypingModeToggle.languageOverride = "en"
        assertEquals(TypingModeToggle.Target.AutoCorrect("en", true), TypingModeToggle.toggle(context))
        assertTrue(TypingModeToggle.autoCorrectActive(context))
    }

    @Test
    fun `with auto-correction off everywhere there is nothing to switch`() {
        SettingsManager.setAutoCorrectEnabled(context, false)
        TypingModeToggle.onLayoutLoaded("qwerty")
        TypingModeToggle.languageOverride = "en"
        assertEquals(TypingModeToggle.Target.Nothing, TypingModeToggle.toggle(context))
        assertFalse(SettingsManager.getAutoCorrectEnabled(context))
    }

    @Test
    fun `what the button switches follows the language`() {
        fun t(telex: Boolean, auto: Boolean, lang: String?, off: Set<String> = emptySet()) =
            TypingModeToggle.targetFor(telex, spellCheck = true, autoCorrect = auto, language = lang, offLanguages = off)
        assertEquals(TypingModeToggle.Target.SpellCheck(true), t(telex = true, auto = true, lang = "vi"))
        assertEquals(TypingModeToggle.Target.AutoCorrect("en", true), t(telex = false, auto = true, lang = "en"))
        assertEquals(TypingModeToggle.Target.AutoCorrect("en", false), t(false, true, "en", setOf("en")))
        assertEquals(TypingModeToggle.Target.Nothing, t(telex = false, auto = false, lang = "en"))
        assertEquals(TypingModeToggle.Target.Nothing, t(telex = false, auto = true, lang = null))
    }

    @Test
    fun `ctrl G gets the command when it is free, once`() {
        SettingsManager.initializeNavModeMappingsFile(context)
        assertEquals(null, ctrlG())
        TypingModeToggle.assignCtrlGIfFree(context)
        assertEquals(KeyMappingLoader.CtrlMapping("command", TypingModeToggle.COMMAND_ID), ctrlG())
        // The rest of the map is kept.
        assertEquals("copy", KeyMappingLoader.loadCtrlKeyMappings(context.assets, context)[KeyEvent.KEYCODE_C]?.value)

        // Removed by the user later: not put back.
        val without = KeyMappingLoader.loadCtrlKeyMappings(context.assets, context) - KeyEvent.KEYCODE_G
        SettingsManager.saveNavModeKeyMappings(context, without)
        TypingModeToggle.assignCtrlGIfFree(context)
        assertEquals(null, ctrlG())
    }

    @Test
    fun `an assigned ctrl G is left alone`() {
        SettingsManager.initializeNavModeMappingsFile(context)
        val mine = KeyMappingLoader.CtrlMapping("keycode", "DPAD_UP")
        SettingsManager.saveNavModeKeyMappings(
            context, KeyMappingLoader.loadCtrlKeyMappings(context.assets, context) + (KeyEvent.KEYCODE_G to mine),
        )
        TypingModeToggle.assignCtrlGIfFree(context)
        assertEquals(mine, ctrlG())
    }

    @Test
    fun `the command can go on keys and the button in the bar settings`() {
        val target = TypingModeToggle.targets(context, CommandSourceId.Plektra).single()
        assertEquals(TypingModeToggle.COMMAND_ID, target.id)
        assertTrue(CommandSurface.AssignedKey in target.defaultSurfaces)
        assertTrue(CommandSurface.NavMode in target.defaultSurfaces)
        assertTrue(TypingModeToggle.BAR_BUTTON in SettingsManager.getAvailableStatusBarButtons())
    }
}
