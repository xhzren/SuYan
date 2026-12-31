package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import cn.lumina.host.Entry
import cn.lumina.host.PluginRuntime
import cn.lumina.plugin.*
import cn.lumina.plugins.builtIns

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class PluginCenterActivity : Activity() {
    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, PluginCenterActivity::class.java))
    }

    private val adapter by lazy { PluginAdapter(this) }
    private val runtime by lazy { PluginRuntime(builtIns(), AndroidPluginStore(this), adapter) }
    private var selected: Entry? = null
    private var scroll: ScrollView? = null
    private var failure: String? = null
    private var savedY = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        selected = runtime.entries.find { it.plugin.id == state?.getString("selected") && runtime.enabled(it) }
        savedY = state?.getInt("scroll") ?: 0
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("selected", selected?.plugin?.id)
        out.putInt("scroll", scroll?.scrollY ?: 0)
    }

    override fun onResume() {
        super.onResume()
        render(scroll?.scrollY ?: savedY)
    }

    override fun onStop() {
        runtime.close()
        super.onStop()
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        adapter.picked(code, result, data)
    }

    override fun onBackPressed() {
        if (selected == null) finish() else show(null)
    }

    private fun show(entry: Entry?) {
        selected = entry
        render()
    }

    private fun guard(entry: Entry, work: () -> Unit) {
        try { work() } catch (_: Exception) {
            runtime.enable(entry, false)
            failure = "「${entry.plugin.title}」运行异常，已停用。其他插件可继续使用。"
            show(null)
        }
    }

    private fun render(y: Int = 0) {
        runtime.close()
        val entry = selected?.takeIf(runtime::enabled)
        selected = entry
        val root = pluginLayout()
        val bar = root.pluginBar(entry?.plugin?.title ?: "插件中心", ::onBackPressed)
        val list = root.pageList()
        val viewport = list.parent as ScrollView
        scroll = viewport
        if (entry == null) {
            list.groupTitle("内置插件　·　已启用 ${runtime.entries.count(runtime::enabled)} / ${runtime.entries.size}")
            list.noteLine("随映柔一起安装。启用后点开插件使用，停用会保留独立设置。")
            failure?.let { list.gap(12); list.noteLine(it, 14, pop) }
            list.gap(20)
            for (item in runtime.entries) card(list, item)
        } else {
            bar.put(label("重置", 14, accent, true).tap {
                AlertDialog.Builder(this).setTitle("重置插件设置？")
                    .setMessage("只清除「${entry.plugin.title}」的选项。已保存的美颜和播放设置保持不变。")
                    .setNegativeButton("取消", null).setPositiveButton("重置") { _, _ ->
                        runtime.reset(entry)
                        render()
                    }.show()
            }, 64, 46)
            guard(entry) { runtime.page(entry).forEach { display(list, entry, it) } }
        }
        if (y > 0) viewport.post { viewport.scrollTo(0, y) }
    }

    private fun card(list: LinearLayout, entry: Entry) {
        val plugin = entry.plugin
        val enabled = runtime.enabled(entry)
        val card = list.put(row(true).apply {
            background = shape(tile, 20)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }, F, W)
        val title = card.put(row(), F, 48)
        title.put(symbol(if (Capability.BEAUTY in plugin.capabilities) "beauty" else "folder",
            plugin.title, if (enabled) ink else accent, 20).apply {
            background = shape(if (enabled) accent else plum, 14)
        }, 40, 40)
        title.gap(12)
        title.put(label(plugin.title, 17, paper, true).apply { gravity = Gravity.CENTER_VERTICAL }, 0, 46, 1f)
        title.put(label("v" + plugin.version, 12, dim))
        card.gap(10)
        card.noteLine(plugin.description, 14, paper)
        card.gap(12)
        if (entry.problem != null) {
            card.noteLine(entry.problem.orEmpty(), 13, pop)
        } else {
            val actions = card.put(row(), F, 48)
            actions.put(label(if (enabled) "已启用" else "未启用", 13, if (enabled) accent else dim), W, 40)
            actions.gap()
            if (enabled) {
                actions.put(label("停用", 14, dim).tap {
                    runtime.enable(entry, false)
                    render(scroll?.scrollY ?: 0)
                }, 62, 46)
            }
            actions.put(label(if (enabled) "打开" else "启用", 15, ink, true).tap(accent, 20) {
                if (enabled) show(entry) else authorize(entry)
            }, 88, 42)
        }
        list.gap(14)
    }

    private fun authorize(entry: Entry) {
        val actions = entry.plugin.capabilities.joinToString("\n") { "• " + when (it) {
            Capability.STATUS -> "查看已保存的风格、总强度、开关、缓冲时长和共享状态"
            Capability.BEAUTY -> "查看内置风格，在你确认后保存美颜配方"
            Capability.STREAM -> "输入或确认 HTTPS 直链后播放"
            Capability.LOCAL -> "由你选择本地视频"
            Capability.PLAYER -> "打开播放器"
            Capability.ROLES -> "打开角色库"
            Capability.OVERLAY -> "打开悬浮美颜，仍需系统授权"
            Capability.BUFFER -> "打开播放缓冲"
            Capability.CAPTURE -> "打开截图与延迟"
            Capability.DEBUG -> "打开调试显示"
            Capability.PLAYER_CAPTIONS -> "为内置播放器添加 CC 开关，开启后由映柔读取当前音轨并在本机显示字幕"
            Capability.TRANSLATE -> "由映柔在本机翻译播放器字幕，按需下载或导入翻译模型"
            Capability.TRANSCRIBE -> "选择本地音视频进行离线转写，按需下载或导入模型，手动导出字幕"
        } }.ifEmpty { "仅使用插件自己的设置" }
        AlertDialog.Builder(this).setTitle("启用「${entry.plugin.title}」？").setMessage(actions)
            .setNegativeButton("取消", null).setPositiveButton("启用") { _, _ ->
                failure = null
                runtime.enable(entry, true)
                show(entry)
            }.show()
    }

    private fun display(list: LinearLayout, entry: Entry, item: Item) {
        fun change(value: Int) = guard(entry) {
            runtime.change(item, value)
            render(scroll?.scrollY ?: 0)
        }
        when (item) {
            is Item.Note -> { list.noteLine(item.text, 14, paper); list.gap(16) }
            is Item.Heading -> list.groupTitle(item.title)
            is Item.PlayerCaptions -> {
                list.put(Switch(this).apply {
                    text = "美颜播放器字幕"
                    textSize = 16f
                    setTextColor(paper)
                    isChecked = item.enabled
                    setOnCheckedChangeListener { _, on -> change(if (on) 1 else 0) }
                }, F, 56)
            }
            is Item.Choice -> list.option("settings", item.title, item.items[item.selected]) {
                AlertDialog.Builder(this).setTitle(item.title)
                    .setSingleChoiceItems(item.items.toTypedArray(), item.selected) { dialog, index ->
                        dialog.dismiss()
                        change(index)
                    }.setNegativeButton("取消", null).show()
            }
            is Item.Slider -> {
                val value = list.put(label("", 15, paper, true), F, 38)
                fun update(n: Int) { value.text = item.title + "　" + n }
                update(item.value)
                list.put(SeekBar(this).apply {
                    contentDescription = item.title
                    min = item.range.first
                    max = item.range.last
                    progress = item.value
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        private var dragging = false
                        override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                        override fun onStopTrackingTouch(bar: SeekBar) { change(bar.progress) }
                        override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) {
                            update(n)
                            if (user && !dragging) change(n)
                        }
                    })
                }, F, 54)
                list.gap(16)
            }
            is Item.Button -> {
                val icon = when (item.command.capability) {
                    Capability.BEAUTY -> "beauty"
                    Capability.TRANSCRIBE -> "play"
                    Capability.STREAM -> "link"
                    Capability.LOCAL -> "folder"
                    Capability.PLAYER -> "play"
                    Capability.ROLES -> "role"
                    Capability.OVERLAY -> "overlay"
                    else -> "settings"
                }
                list.option(icon, item.title, item.detail, item.primary) {
                    guard(entry) { runtime.invoke(item) }
                }
            }
        }
    }
}
