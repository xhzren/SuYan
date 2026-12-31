package cn.lumina.plugins

import cn.lumina.plugin.*
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val snapshot = Status("原生", 63, true, false, 0)
    @Test fun builtInsHaveDistinctIdsAndRequestOnlyDeclaredCommands() {
        val all = builtIns()
        assertEquals(all.size, all.map { it.id }.distinct().size)
        for (plugin in all) {
            val items = plugin.page(Inputs(emptyMap(), listOf("原生"), snapshot))
            for (button in items.filterIsInstance<Item.Button>()) {
                assertTrue(button.command.capability in plugin.capabilities)
            }
        }
    }
    @Test fun sceneRespectsHostStylesAndSavedOptions() {
        val scene = sceneRecipes()
        val inputs = Inputs(mapOf("scene" to 1, "amount" to 61), listOf("原生", "经典"), null)
        val apply = scene.page(inputs).filterIsInstance<Item.Button>().single().command as Command.Recipe
        assertEquals("经典", apply.style)
        assertEquals(61, apply.amount)
        assertTrue(scene.page(inputs.copy(styles = emptyList())).none { it is Item.Button })
    }
    @Test fun tinyAsrSharesItsLanguageAndDefaultsToSubtitlesOff() {
        val plugin = builtIns().single { it.id == "tinyasr" }
        assertEquals(setOf(Capability.TRANSCRIBE, Capability.PLAYER_CAPTIONS), plugin.capabilities)
        for ((i, lang) in Command.Language.entries.withIndex()) {
            val page = plugin.page(Inputs(mapOf("language" to i), emptyList(), null))
            assertEquals(Item.PlayerCaptions("captions", lang, false), page.filterIsInstance<Item.PlayerCaptions>().single())
            val on = plugin.page(Inputs(mapOf("language" to i, "captions" to 1), emptyList(), null))
            assertEquals(Item.PlayerCaptions("captions", lang, true), on.filterIsInstance<Item.PlayerCaptions>().single())
            assertEquals(Command.Transcribe(lang), page.filterIsInstance<Item.Button>().single().command)
        }
        assertThrows(IllegalArgumentException::class.java) { Command.Open(Capability.TRANSCRIBE) }
    }
    @Test fun shortcutsPinOneEntryWithoutDuplicatingIt() {
        val buttons = viewingShortcuts().page(Inputs(mapOf("pin" to 3), emptyList(), snapshot))
            .filterIsInstance<Item.Button>()
        assertEquals(8, buttons.map { it.command }.distinct().size)
        assertEquals(Capability.ROLES, buttons.first().command.capability)
        assertEquals(1, buttons.count { it.primary })
    }

    @Test fun translationIsAnIndependentPluginAndDoesNotChangeAsrPermissions() {
        val p = builtIns().single { Capability.TRANSLATE in it.capabilities }
        assertEquals(setOf(Capability.TRANSLATE), p.capabilities)
        val page = p.page(Inputs(emptyMap(), emptyList(), null))
        assertEquals(listOf(1, 0), page.filterIsInstance<Item.Choice>().map { it.selected })
        assertEquals(Command.Open(Capability.TRANSLATE), page.filterIsInstance<Item.Button>().single().command)
        assertEquals(TranslationOptions.Mode.ORIGINAL, TranslationOptions.read(mapOf("mode" to -1)).mode)
    }
}
