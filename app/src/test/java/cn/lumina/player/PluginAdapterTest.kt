package cn.lumina.player

import cn.lumina.plugin.Command
import cn.lumina.plugin.Inputs
import cn.lumina.plugin.Item
import cn.lumina.plugin.Capability
import cn.lumina.plugins.builtIns
import org.junit.Assert.*
import org.junit.Test

class PluginAdapterTest {
    @Test fun playbackHostCanBindExactlyOneAppOwnedPlayerField() {
        val field = requireNotNull(PlaybackBinding.field)
        assertEquals(MainActivity::class.java, field.declaringClass)
        assertEquals(androidx.media3.exoplayer.ExoPlayer::class.java, field.type)
        assertFalse(java.lang.reflect.Modifier.isStatic(field.modifiers))
    }

    @Test fun recipeUsesNativeCurveAndDoesNotModifyPreset() {
        val base = Look.looks.getValue("原生")
        val before = base.values()
        val (name, controls) = Command.Recipe("原生", 63, mapOf("SMOOTH" to 20, "FOREHEAD" to -32)).resolveLook()
        assertEquals("自定", name)
        assertEquals(63, controls.amount)
        assertEquals(.2f, controls.look.smooth)
        assertEquals(-.32f, controls.look.strength(Knob.FOREHEAD))
        assertEquals(base.finish, controls.look.finish)
        assertEquals(base.makeup, controls.look.makeup)
        assertArrayEquals(before, base.values(), 0f)
        assertEquals("原生", Command.Recipe("原生", 100).resolveLook().first)
    }
    @Test fun badRecipeNeverClampsIntoAnotherMeaning() {
        val recipes = listOf(Command.Recipe("未知", 80), Command.Recipe("原生", 101),
            Command.Recipe("原生", 40, mapOf("IRIS" to -51)),
            Command.Recipe("原生", 40, mapOf("UNKNOWN" to 10)),
            Command.Recipe("精致", 40, mapOf("SHADOW" to 50)))
        for (recipe in recipes) assertThrows(IllegalArgumentException::class.java) { recipe.resolveLook() }
    }
    @Test fun allBuiltInScenesResolveAgainstActualPlayerStyles() {
        val plugin = builtIns().single { Capability.BEAUTY in it.capabilities }
        val inputs = Inputs(emptyMap(), Look.looks.keys.toList(), null)
        val scenes = plugin.page(inputs).filterIsInstance<Item.Choice>().single()
        assertEquals(3, scenes.items.size)
        for (i in scenes.items.indices) {
            val page = plugin.page(inputs.copy(options = mapOf(scenes.key to i)))
            val recipe = page.filterIsInstance<Item.Button>().single().command as Command.Recipe
            assertTrue(recipe.resolveLook().second.on)
        }
    }
    @Test fun pluginStreamsAcceptOnlyConfirmedHttpsAddresses() {
        assertTrue(validPluginStream("https://example.org/path/流.m3u8?token=abc"))
        for (value in listOf("content://example/test", "file:///private", "http://example.org/",
            "https://me@example.org/v", "https:///no-host", "https://example.org:99999/",
            "https://a/\nother", "https://x/" + "a".repeat(2049))) assertFalse(validPluginStream(value))
    }
}
