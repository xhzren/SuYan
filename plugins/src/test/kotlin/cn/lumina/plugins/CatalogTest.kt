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
    @Test fun shortcutsPinOneEntryWithoutDuplicatingIt() {
        val buttons = viewingShortcuts().page(Inputs(mapOf("pin" to 3), emptyList(), snapshot))
            .filterIsInstance<Item.Button>()
        assertEquals(8, buttons.map { it.command }.distinct().size)
        assertEquals(Capability.ROLES, buttons.first().command.capability)
        assertEquals(1, buttons.count { it.primary })
    }
}
