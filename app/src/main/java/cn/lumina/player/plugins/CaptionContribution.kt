package cn.lumina.player

import android.app.AlertDialog
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Player
import cn.lumina.host.Entry
import cn.lumina.host.PluginRuntime
import cn.lumina.plugin.Command
import cn.lumina.plugin.Item
import cn.lumina.speech.PlaybackCaptions
import cn.lumina.speech.SpeechActivity

/** Trusted Android binding of Item.PlayerCaptions. Only the plugin's own two views are modified. */
internal class CaptionContribution(
    private val activity: MainActivity, private val runtime: PluginRuntime, private val entry: Entry
) {
    private val main = Handler(Looper.getMainLooper())
    private var page = runtime.page(entry)
    private val item get() = page.filterIsInstance<Item.PlayerCaptions>().single()
    private var player: Player? = null
    private var track: PlaybackCaptions? = null
    private var dialog: AlertDialog? = null
    private var pending = false
    private var firstResult = true
    private var hintUntil = 0L
    private var waitingSince = 0L
    private val translation = CaptionTranslation(activity)
    private val button = activity.label("CC", 14, paper, true).apply {
        isFocusable = true
        setOnClickListener { guarded { toggle() } }
        setOnLongClickListener { guarded { languageMenu() }; true }
    }
    private val strip = FrameLayout(activity).apply { visibility = View.GONE }
    private val line = activity.label("", 17, paper, true).apply {
        isSingleLine = false
        maxLines = 3
        setPadding(dp(9), dp(4), dp(9), dp(4))
        setShadowLayer(3f, 0f, 1f, 0xff000000.toInt())
        background = activity.shape(0xb0000000.toInt(), 6)
        strip.addView(this, FrameLayout.LayoutParams(W, W, Gravity.CENTER))
    }
    private fun dp(value: Int) = activity.dp(value)

    fun authorized() = runtime.enabled(entry)
    private fun guarded(action: () -> Unit) {
        if (player == null || !authorized()) return unmount()
        runCatching(action).onFailure { unmount() }
    }

    fun mount(ex: Player, root: FrameLayout, top: LinearLayout, bottom: LinearLayout) {
        val changed = player !== ex
        if (changed) {
            unmount()
            player = ex
            page = runtime.page(entry)
        }
        if (button.parent !== top) {
            (button.parent as? ViewGroup)?.removeView(button)
            top.put(button, 42, 40)
            paintButton()
        }
        if (changed && item.enabled && source()?.scheme == "content") start(manual = false)
        if (track == null) return
        val right = (bottom.layoutParams as FrameLayout.LayoutParams).rightMargin
        val inset = if (bottom.visibility == View.VISIBLE) bottom.height - bottom.paddingTop else 0
        val margin = dp(16) + inset.coerceAtLeast(0)
        val params = strip.layoutParams as? FrameLayout.LayoutParams
        if (strip.parent !== root || params?.bottomMargin != margin || params.rightMargin != right) {
            val next = FrameLayout.LayoutParams(F, W, Gravity.BOTTOM).apply {
                bottomMargin = margin
                rightMargin = right
            }
            strip.setPadding(dp(12), 0, dp(12), 0)
            if (strip.parent !== root) root.addView(strip, next) else strip.layoutParams = next
        }
    }

    private fun source(): Uri? = player?.currentMediaItem?.localConfiguration?.uri

    private fun paintButton() {
        val on = track != null
        button.text = if (pending) "···" else "CC"
        button.setTextColor(if (on) ink else paper)
        button.background = activity.shape(if (on) accent else 0x8829213b.toInt(), 13)
        button.contentDescription = when {
            pending -> "字幕识别中，点按关闭"
            on -> "关闭字幕"
            else -> "开启字幕，长按选择语言"
        }
    }

    private fun change(option: Item, value: Int) {
        runtime.change(option, value)
        page = runtime.page(entry)
    }

    private fun toggle() {
        val uri = source() ?: return
        if (track != null) {
            stop()
            if (uri.scheme == "content") change(item, 0)
        } else if (uri.scheme == "content") {
            start(manual = true)
        } else if (uri.scheme in setOf("https", "http") && player?.isCurrentMediaItemLive != true &&
            !uri.path.orEmpty().lowercase().endsWith(".m3u8") && !uri.path.orEmpty().lowercase().endsWith(".mpd")) {
            dialog = AlertDialog.Builder(activity).setTitle("本次播放开启网络字幕？")
                .setMessage("识别会再次读取视频直链，增加网络流量。仅支持可定位的普通视频，音频留在本机。")
                .setNegativeButton("取消", null)
                .setPositiveButton("开启") { _, _ -> guarded { start(manual = true) } }.show()
        } else message("字幕暂不支持直播、HLS 或 DASH")
    }

    private fun languageMenu() {
        val choices = Command.Language.entries
        val selection = page.filterIsInstance<Item.Choice>().single { it.key == item.languageKey }
        val status = track?.let { captions ->
            val info = captions.info()
            when {
                info != null -> "音轨 ${info.audioTrack} · 本段 ${info.lines} 条字幕"
                pending -> "正在识别${item.language.title}"
                else -> "正在识别后续对白"
            }
        }
        dialog = AlertDialog.Builder(activity).setTitle(status?.let { "音轨语言\n$it" } ?: "音轨语言")
            .setSingleChoiceItems(choices.map { it.title }.toTypedArray(), selection.selected) { d, i ->
                d.dismiss()
                guarded {
                    val running = track != null
                    stop()
                    change(selection, i)
                    if (running || (item.enabled && source()?.scheme == "content")) start(manual = true)
                }
            }.setNeutralButton("管理模型") { _, _ ->
                guarded { SpeechActivity.open(activity, item.language.code) }
            }.apply {
                if (translation.enabled) setPositiveButton("字幕翻译") { _, _ ->
                    guarded { translation.menu { if (track != null) translation.start(item.language) } }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun start(manual: Boolean) {
        val uri = source() ?: return
        val language = item.language
        if (!PlaybackCaptions.installed(activity, language.code)) {
            if (!manual) return message("未安装${language.title}模型，长按 CC 管理模型")
            dialog = AlertDialog.Builder(activity).setTitle("需要${language.title}字幕模型")
                .setMessage("可从本地导入或下载模型。准备好后返回播放页。")
                .setPositiveButton("管理模型") { _, _ -> guarded { SpeechActivity.open(activity, language.code) } }
                .setNegativeButton("取消", null).show()
            return
        }
        if (manual && uri.scheme == "content" && !item.enabled) change(item, 1)
        track = PlaybackCaptions(activity, language.code, uri) { reason ->
            stop()
            message(reason)
        }
        translation.start(language)
        pending = true
        firstResult = true
        waitingSince = SystemClock.uptimeMillis()
        hintUntil = 0L
        paintButton()
        button.requestLayout()
        main.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() = guarded {
            val ex = player ?: return@guarded
            val captions = track ?: return@guarded
            val audio = ex.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            val position = ex.currentPosition
            val text = captions.at(position, ex.duration, audio.indexOfFirst { it.isSelected }, audio.size)
            val now = SystemClock.uptimeMillis()
            if (pending != (text == null)) {
                pending = text == null
                waitingSince = now
                hintUntil = 0L
                paintButton()
            }
            val subtitle = translation.display(text.orEmpty(), captions)
            // Status belongs only to the overlay, never the translator or the cue cache.
            val rendered = when {
                subtitle.isNotBlank() -> {
                    firstResult = false
                    hintUntil = 0L
                    subtitle
                }
                pending -> if (firstResult || now - waitingSince > 1500)
                    "正在识别${item.language.title}对白…" else ""
                firstResult || now < hintUntil -> {
                    val info = captions.info()
                    if (firstResult) {
                        firstResult = false
                        hintUntil = now + 3500
                    }
                    when {
                        info == null -> ""
                        info.lines == 0 -> "本段未识别到${item.language.title}对白 · 长按 CC 核对语言"
                        info.nextMs != null -> "已识别 ${info.lines} 条字幕 · 等待下一句"
                        else -> "本段对白已结束 · 可回看字幕"
                    }
                }
                else -> ""
            }
            val visible = rendered.isNotBlank()
            if (visible && line.text != rendered) {
                line.maxLines = if ('\n' in rendered) 5 else 3
                line.text = rendered
            }
            strip.visibility = if (visible) View.VISIBLE else View.GONE
            main.postDelayed(this, if (ex.isPlaying) 65L else 180L)
        }
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    private fun stop() {
        main.removeCallbacks(tick)
        translation.stop()
        track?.close()
        track = null
        pending = false
        strip.visibility = View.GONE
        line.text = ""
        (strip.parent as? ViewGroup)?.removeView(strip)
        paintButton()
    }

    fun unmount() {
        if (player == null) return
        player = null
        dialog?.dismiss()
        dialog = null
        stop()
        (button.parent as? ViewGroup)?.removeView(button)
    }

    fun close() {
        unmount()
        runtime.close()
    }
}
