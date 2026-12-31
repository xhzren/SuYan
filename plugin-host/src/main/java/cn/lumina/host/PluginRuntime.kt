package cn.lumina.host

import cn.lumina.plugin.*

interface PluginStore {
    fun grant(id: String): String?
    fun grant(id: String, value: String?)
    fun options(id: String): Map<String, Int>
    fun save(id: String, key: String, value: Int)
    fun reset(id: String)
}

interface HostFeatures {
    fun status(): Status
    fun styles(): List<String>
    fun invoke(command: Command)
}

class Entry internal constructor(val plugin: Plugin, val problem: String?) {
    internal val permission = listOf(plugin.api, plugin.version, plugin.capabilities.map { it.name }.sorted())
        .joinToString("|")
}

/** Owns one displayed page. A detached button or slider cannot call back into the app. */
class PluginRuntime(catalog: List<Plugin>, private val store: PluginStore, private val host: HostFeatures) {
    val entries = catalog.map { plugin ->
        Entry(plugin, when {
            !plugin.id.matches(Regex("[a-z][a-z0-9_.-]{1,63}")) -> "标识无效"
            catalog.count { it.id == plugin.id } != 1 -> "标识重复"
            plugin.api != API_VERSION -> "接口版本不兼容"
            else -> null
        })
    }
    private var active: Entry? = null
    private var items: List<Item> = emptyList()

    fun enabled(entry: Entry) = entry in entries && entry.problem == null &&
        store.grant(entry.plugin.id) == entry.permission

    // Read the translation grant without displacing the active caption controls.
    fun translation(): TranslationOptions? {
        val entry = entries.singleOrNull { Capability.TRANSLATE in it.plugin.capabilities && enabled(it) }
            ?: return null
        return TranslationOptions.read(store.options(entry.plugin.id))
    }

    fun enable(entry: Entry, value: Boolean) {
        require(entry in entries && entry.problem == null)
        if (entry === active) close()
        store.grant(entry.plugin.id, if (value) entry.permission else null)
    }

    fun close() {
        active = null
        items = emptyList()
    }

    fun reset(entry: Entry) {
        require(entry in entries && entry.problem == null)
        if (entry === active) close()
        store.reset(entry.plugin.id)
    }

    fun page(entry: Entry): List<Item> {
        close()
        check(enabled(entry))
        val plugin = entry.plugin
        val inputs = Inputs(store.options(plugin.id).toMap(),
            if (Capability.BEAUTY in plugin.capabilities) host.styles().toList() else emptyList(),
            if (Capability.STATUS in plugin.capabilities) host.status() else null)
        val result = plugin.page(inputs).toList()
        require(result.size <= 64)
        val keys = mutableSetOf<String>()
        require(result.count { it is Item.PlayerCaptions } <= 1)
        fun key(value: String) = require(value.matches(Regex("[a-z][a-z0-9_]{0,39}")) && keys.add(value))
        for (item in result) when (item) {
            is Item.PlayerCaptions -> {
                require(Capability.PLAYER_CAPTIONS in plugin.capabilities)
                val choice = result.filterIsInstance<Item.Choice>().single { it.key == item.languageKey }
                require(choice.items == Command.Language.entries.map { it.title } && choice.selected == item.language.ordinal)
                key(item.key)
            }
            is Item.Choice -> {
                key(item.key)
                require(item.items.size in 1..20 && item.selected in item.items.indices)
            }
            is Item.Slider -> {
                key(item.key)
                require(item.value in item.range && item.range.first >= -10000 && item.range.last <= 10000)
            }
            is Item.Button -> require(item.command.capability in plugin.capabilities)
            else -> Unit
        }
        active = entry
        items = result
        return result
    }

    private fun checkItem(item: Item): Plugin {
        val entry = checkNotNull(active)
        check(enabled(entry) && items.any { it === item })
        return entry.plugin
    }

    fun change(item: Item, value: Int) {
        val plugin = checkItem(item)
        val key = when (item) {
            is Item.PlayerCaptions -> item.key.also { require(value in 0..1) }
            is Item.Choice -> item.key.also { require(value in item.items.indices) }
            is Item.Slider -> item.key.also { require(value in item.range) }
            else -> error("不是可调整项")
        }
        store.save(plugin.id, key, value)
        close()
    }

    fun invoke(button: Item.Button) {
        val plugin = checkItem(button)
        require(button.command.capability in plugin.capabilities)
        host.invoke(button.command)
    }
}
