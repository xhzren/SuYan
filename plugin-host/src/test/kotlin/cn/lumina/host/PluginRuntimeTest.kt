package cn.lumina.host

import cn.lumina.plugin.*
import org.junit.Assert.*
import org.junit.Test

class PluginRuntimeTest {
    private val grants = mutableMapOf<String, String?>()
    private val prefs = mutableMapOf<String, MutableMap<String, Int>>()
    private val store = object : PluginStore {
        override fun grant(id: String) = grants[id]
        override fun grant(id: String, value: String?) { grants[id] = value }
        override fun options(id: String) = prefs[id].orEmpty()
        override fun save(id: String, key: String, value: Int) { prefs.getOrPut(id) { mutableMapOf() }[key] = value }
        override fun reset(id: String) { prefs.remove(id) }
    }
    private val calls = mutableListOf<Command>()
    private var snapshots = 0
    private val features = object : HostFeatures {
        override fun status() = Status("原生", 80, true, false, 0).also { snapshots++ }
        override fun styles() = listOf("原生").also { snapshots++ }
        override fun invoke(command: Command) { calls.add(command) }
    }
    private val basic = Plugin("sample", "例子", "", "1", setOf(Capability.LOCAL)) {
        listOf(Item.Slider("强度", "amount", it.options["amount"] ?: 12),
            Item.Button("选择视频", "", Command.Open(Capability.LOCAL)))
    }
    private fun runtime(vararg items: Plugin) = PluginRuntime(items.toList(), store, features)

    @Test fun emptyAndDisabledAreInert() {
        assertTrue(runtime().entries.isEmpty())
        var created = 0
        val host = runtime(basic.copy(page = { created++; emptyList() }))
        val entry = host.entries.single()
        assertFalse(host.enabled(entry))
        assertThrows(IllegalStateException::class.java) { host.page(entry) }
        host.enable(entry, true)
        assertEquals(0, created)
        assertTrue(calls.isEmpty() && prefs.isEmpty() && snapshots == 0)
    }

    @Test fun incompatibleDuplicateAndInvalidIdsFailClosed() {
        val host = runtime(basic, basic, basic.copy(id = "/bad"), basic.copy(id = "later", api = 2))
        for (entry in host.entries) {
            assertNotNull(entry.problem)
            assertThrows(IllegalArgumentException::class.java) { host.enable(entry, true) }
        }
        assertTrue(grants.isEmpty())
    }

    @Test fun grantsAreBoundToVersionAndCapabilities() {
        val host = runtime(basic)
        host.enable(host.entries.single(), true)
        fun enabled(p: Plugin) = runtime(p).let { it.enabled(it.entries.single()) }
        assertTrue(enabled(basic))
        assertFalse(enabled(basic.copy(version = "2")))
        assertFalse(enabled(basic.copy(capabilities = setOf(Capability.STATUS))))
    }

    @Test fun readsAreOptInAndUndeclaredRequestsCannotRun() {
        val host = runtime(basic.copy(page = {
            assertNull(it.status)
            assertTrue(it.styles.isEmpty())
            listOf(Item.Button("角色", "", Command.Open(Capability.ROLES)))
        }))
        val entry = host.entries.single()
        host.enable(entry, true)
        assertThrows(IllegalArgumentException::class.java) { host.page(entry) }
        assertEquals(0, snapshots)
        assertTrue(calls.isEmpty())
    }

    @Test fun detachedOrForgedButtonsAndExternalRevocationAreRejected() {
        val host = runtime(basic)
        val entry = host.entries.single()
        host.enable(entry, true)
        val button = host.page(entry).last() as Item.Button
        host.invoke(button)
        assertThrows(IllegalStateException::class.java) { host.invoke(button.copy()) }
        host.close()
        assertThrows(IllegalStateException::class.java) { host.invoke(button) }
        val next = host.page(entry).last() as Item.Button
        grants.clear()
        assertThrows(IllegalStateException::class.java) { host.invoke(next) }
        assertEquals(listOf(button.command), calls)
    }

    @Test fun optionsAreLocalBoundedAndResetIndependentlyOfGrants() {
        val host = runtime(basic, basic.copy(id = "other"))
        val (a, b) = host.entries
        host.enable(a, true)
        host.enable(b, true)
        val slider = host.page(a).first() as Item.Slider
        assertThrows(IllegalArgumentException::class.java) { host.change(slider, 101) }
        host.change(slider, 91)
        assertThrows(IllegalStateException::class.java) { host.change(slider, 88) }
        host.enable(a, false)
        val other = host.page(b).first() as Item.Slider
        assertEquals(12, other.value)
        host.change(other, 24)
        host.enable(a, true)
        assertEquals(91, (host.page(a).first() as Item.Slider).value)
        host.reset(a)
        assertTrue(host.enabled(a))
        assertEquals(12, (host.page(a).first() as Item.Slider).value)
        assertEquals(24, (host.page(b).first() as Item.Slider).value)
    }

    @Test fun aBrokenPageCannotUsePreviousPageOrDisableAnotherPlugin() {
        val host = runtime(basic, basic.copy(id = "throws", page = { error("broken") }),
            basic.copy(id = "invalid", page = { listOf(Item.Choice("", "choice", emptyList(), 0)) }))
        host.entries.forEach { host.enable(it, true) }
        val (good, broken, invalid) = host.entries
        val button = host.page(good).last() as Item.Button
        assertThrows(IllegalStateException::class.java) { host.page(broken) }
        assertThrows(IllegalStateException::class.java) { host.invoke(button) }
        assertThrows(IllegalArgumentException::class.java) { host.page(invalid) }
        host.invoke(host.page(good).last() as Item.Button)
        assertEquals(1, calls.size)
    }

    @Test fun playerExtensionRequiresItsOwnGrantAndLiveOption() {
        val toggle = Item.PlayerCaptions("captions", Command.Language.JAPANESE, false)
        val invalid = runtime(basic.copy(page = { listOf(toggle) }))
        invalid.enable(invalid.entries.single(), true)
        assertThrows(IllegalArgumentException::class.java) { invalid.page(invalid.entries.single()) }
        val choice = Item.Choice("语言", "language", Command.Language.entries.map { it.title }, 2)
        val plugin = basic.copy(capabilities = setOf(Capability.PLAYER_CAPTIONS), page = { listOf(choice, toggle) })
        val host = runtime(plugin)
        val entry = host.entries.single()
        assertFalse(host.enabled(entry))
        host.enable(entry, true)
        host.page(entry)
        assertThrows(IllegalArgumentException::class.java) { host.change(toggle, 2) }
        host.change(toggle, 1)
        assertEquals(1, store.options(plugin.id)["captions"])
        assertThrows(IllegalStateException::class.java) { host.change(toggle, 0) }
        host.page(entry)
        host.enable(entry, false)
        assertThrows(IllegalStateException::class.java) { host.change(toggle, 0) }
        assertThrows(IllegalArgumentException::class.java) { Command.Open(Capability.PLAYER_CAPTIONS) }
    }

    @Test fun readCapabilityIsNotANavigationTarget() {
        assertThrows(IllegalArgumentException::class.java) { Command.Open(Capability.STATUS) }
    }

    @Test fun translationIsGrantBoundAndKeepsOtherPluginControlsAlive() {
        val mt = Plugin("mt", "翻译", "", "1", setOf(Capability.TRANSLATE)) { emptyList() }
        val host = runtime(basic, mt)
        val (controls, translator) = host.entries
        host.enable(controls, true)
        val button = host.page(controls).filterIsInstance<Item.Button>().single()
        assertNull(host.translation())
        host.enable(translator, true)
        store.save("mt", "target", 2)
        assertEquals(TranslationOptions(TranslationOptions.Mode.BOTH, Command.Language.JAPANESE), host.translation())
        host.invoke(button)
        host.enable(translator, false)
        assertNull(host.translation())
        assertTrue(runtime(mt.copy(version = "2")).translation() == null)
    }
}
