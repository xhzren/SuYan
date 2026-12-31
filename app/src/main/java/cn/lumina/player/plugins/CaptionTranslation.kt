package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.Toast
import cn.lumina.host.PluginRuntime
import cn.lumina.plugin.Capability
import cn.lumina.plugin.Command
import cn.lumina.plugin.Item
import cn.lumina.plugin.TranslationOptions.Mode
import cn.lumina.plugins.builtIns
import cn.lumina.speech.PlaybackCaptions
import cn.lumina.translation.TranslationModel
import cn.lumina.translation.TranslationSession

/** Optional consumer of caption text. No access to the player, URI, audio or video. */
internal class CaptionTranslation(private val activity: Activity) {
    // A separate runtime keeps changing the translation options from invalidating TinyASR's page.
    private val runtime = PluginRuntime(builtIns(), AndroidPluginStore(activity), PluginAdapter(activity))
    private var session: TranslationSession? = null
    private var dialog: AlertDialog? = null
    private var bilingual = false
    val enabled get() = runtime.translation() != null

    fun start(source: Command.Language) {
        stop()
        val settings = runtime.translation() ?: return
        if (settings.mode == Mode.ORIGINAL || settings.target == source) return
        if (!activity.supportsTranslation) return notifyUser("此设备暂不支持翻译，继续显示原文")
        if (!TranslationModel.ready(activity.translationDir))
            return notifyUser("未安装翻译模型，长按 CC 进入字幕翻译")
        bilingual = settings.mode == Mode.BOTH
        lateinit var next: TranslationSession
        next = TranslationSession(java.io.File(activity.applicationInfo.nativeLibraryDir),
            activity.translationDir, source.code, settings.target.code) {
            activity.runOnUiThread {
                if (session === next) {
                    session = null
                    notifyUser("翻译引擎暂不可用，继续显示原文")
                }
            }
        }
        session = next
    }

    fun display(text: String, track: PlaybackCaptions): String =
        session?.display(text, track.upcoming(), bilingual) ?: text

    fun menu(onChange: () -> Unit) {
        val entry = runtime.entries.singleOrNull {
            Capability.TRANSLATE in it.plugin.capabilities && runtime.enabled(it)
        } ?: return
        val choices = runtime.page(entry).filterIsInstance<Item.Choice>()
        val items = choices.map { it.title + "　" + it.items[it.selected] } + "管理翻译模型"
        dialog = AlertDialog.Builder(activity).setTitle("字幕翻译")
            .setItems(items.toTypedArray()) { _, index ->
                if (!runtime.enabled(entry)) return@setItems
                val option = choices.getOrNull(index)
                if (option == null) {
                    activity.startActivity(Intent(activity, TranslationModelActivity::class.java))
                } else {
                    dialog = AlertDialog.Builder(activity).setTitle(option.title)
                        .setSingleChoiceItems(option.items.toTypedArray(), option.selected) { d, i ->
                            d.dismiss()
                            if (i != option.selected && runtime.enabled(entry)) {
                                runCatching { runtime.change(option, i); onChange() }
                                    .onFailure { stop(); notifyUser("翻译设置未生效，请重新打开字幕") }
                            }
                        }.setNegativeButton("取消", null).show()
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun notifyUser(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    fun stop() {
        dialog?.dismiss()
        dialog = null
        runtime.close()
        session?.close()
        session = null
    }
}
