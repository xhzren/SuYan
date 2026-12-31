package cn.lumina.speech

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SpeechActivity : Activity() {
    companion object {
        private const val MEDIA = 101
        private const val MODEL = 102
        private const val SRT = 103
        private const val TXT = 104
        fun open(context: Context, language: String) {
            require(languages.any { it.code == language })
            context.startActivity(Intent(context, SpeechActivity::class.java).putExtra("language", language))
        }
    }

    private val ink = 0xff100f17.toInt()
    private val paper = 0xfff8f6ff.toInt()
    private val muted = 0xffbcb6cf.toInt()
    private val accent = 0xffc3a7ff.toInt()
    private val tile = 0xff252230.toInt()
    private val model by lazy { languages.single { it.code == intent.getStringExtra("language") } }
    private val dir by lazy { File(noBackupFilesDir, "tinyasr") }
    private val worker = Executors.newSingleThreadExecutor()
    private var job: SpeechJob? = null
    private val cues = ArrayList<Cue>()
    private lateinit var body: LinearLayout
    private var preview: MediaPreview? = null
    private var activeCue = -1
    private val rows = object : BaseAdapter() {
        override fun getCount() = cues.size
        override fun getItem(position: Int) = cues[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val row = old as? LinearLayout ?: column().apply {
                pad(8, 10)
                addView(label("", 12, accent))
                addView(label("", 16))
            }
            val cue = cues[position]
            (row.getChildAt(0) as TextView).text = cue.timing
            (row.getChildAt(1) as TextView).text = cue.text
            row.setBackgroundColor(if (position == activeCue) tile else ink)
            row.setOnClickListener { preview?.seekToCue(position) }
            row.setOnLongClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("字幕", cue.text))
                Toast.makeText(this@SpeechActivity, "已复制字幕", Toast.LENGTH_SHORT).show()
                true
            }
            return row
        }
    }
    private lateinit var status: TextView
    private lateinit var header: LinearLayout
    private lateinit var bar: ProgressBar
    private lateinit var results: ListView
    private var fileName = "TinyASR"

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun View.pad(x: Int, y: Int) = setPadding(dp(x), dp(y), dp(x), dp(y))
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(value: String, size: Int, color: Int = paper) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        setLineSpacing(dp(3).toFloat(), 1f)
        gravity = Gravity.CENTER_VERTICAL
        pad(0, 4)
    }
    private fun button(title: String, primary: Boolean = false, run: () -> Unit) =
        label(title, 15, if (primary) ink else accent).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48)
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(if (primary) accent else tile)
                cornerRadius = dp(17).toFloat()
            }
            setOnClickListener { run() }
        }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (languages.none { it.code == intent.getStringExtra("language") }) return finish()
        val root = column().apply { setBackgroundColor(ink); fitsSystemWindows = true }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            pad(14, 8)
            addView(label("返回", 15, accent).apply {
                gravity = Gravity.CENTER
                setOnClickListener { onBackPressed() }
            }, dp(50), dp(48))
            addView(label("TinyASR · " + model.name, 19).apply {
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("许可", 14, accent).apply {
                gravity = Gravity.CENTER
                setOnClickListener { license() }
            }, dp(50), dp(48))
        }
        root.addView(top, -1, -2)
        header = column()
        status = label("", 14, muted)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        results = ListView(this).apply {
            pad(18, 0)
            addHeaderView(header, null, false)
            adapter = rows
            divider = null
        }
        body = column()
        body.addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        render(if (model.ready(dir)) "选择一个本地文件。仅识别第一条音轨。" else "先准备语言模型。音频始终留在本机。")
    }

    private fun layoutPreview() {
        val panel = preview ?: return
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            resources.configuration.screenWidthDp >= 640
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun params(weight: Float) = if (wide) LinearLayout.LayoutParams(0, -1, weight)
            else LinearLayout.LayoutParams(-1, 0, weight)
        panel.layoutParams = params(if (wide) 0.56f else 0.42f)
        results.layoutParams = params(if (wide) 0.44f else 0.58f)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutPreview()
    }

    private fun row(vararg views: View) {
        header.addView(LinearLayout(this).apply {
            pad(0, 6)
            for ((i, view) in views.withIndex()) {
                if (i > 0) addView(Space(context), dp(10), 1)
                addView(view, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, -1, -2)
    }

    private fun render(note: String) {
        header.removeAllViews()
        val ready = model.ready(dir)
        val active = job
        header.addView(label(model.name + "模型  ·  " + if (ready) "已就绪" else "未安装", 17).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        header.addView(label(model.file + "  ·  离线识别", 13, muted))
        if (active != null) {
            bar.isIndeterminate = true
            header.addView(bar, -1, dp(18))
            row(button("取消任务") {
                active.cancel()
                status.text = "正在停止…"
            })
        } else if (ready) {
            row(button("选择视频或音频", true) { pick(MEDIA) })
            row(button("重新导入") { pick(MODEL) }, button("删除模型") { removeModel() })
        } else {
            row(button("下载模型 · ${model.downloadMb} MB", true) { download() })
            row(button("从本地导入") { pick(MODEL) })
            header.addView(label("可从 TinyASR 官方仓库下载 ${model.file}.gz 后导入，也支持解压后的 .tzf 文件。", 13, muted))
        }
        status.text = note
        header.addView(status)
        if (cues.isNotEmpty() && active == null) {
            row(button("导出 SRT", true) { export(SRT) }, button("导出 TXT") { export(TXT) })
        }
        header.addView(label(if (cues.isEmpty()) "时间轴" else "时间轴 · ${cues.size} 条   点击跳转 · 长按复制", 14, accent))
        rows.notifyDataSetChanged()
        results.setSelection(0)
    }

    private fun license() {
        val license = listOf("LICENSE-EXCEPTION.md", "LICENSE").joinToString("\n\n") {
            assets.open("tinyasr/$it").bufferedReader().use { reader -> reader.readText() }
        }
        AlertDialog.Builder(this).setTitle("TinyASR · GPL-3.0-or-later")
            .setMessage("引擎及模型来源\nhttps://github.com/dkaraush/tinyasr/tree/$REVISION\n\n" +
                "命令行工具源码与构建说明\nhttps://github.com/xhzren/SuYan/tree/v0.31.0/speech/cli\n\n$license")
            .setPositiveButton("关闭", null).show()
    }

    private fun removeModel() {
        AlertDialog.Builder(this).setTitle("删除${model.name}模型？")
            .setMessage("此操作保留其他语言和已经导出的文件。下次使用需重新下载或导入。")
            .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                render(if (File(dir, model.file).delete()) "已删除模型" else "删除失败")
            }.show()
    }

    private fun pick(code: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (code == MEDIA) intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
        openPicker(intent, code)
    }

    private fun export(code: Int) {
        val txt = code == TXT
        openPicker(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (txt) "text/plain" else "application/x-subrip")
            .putExtra(Intent.EXTRA_TITLE, fileName + if (txt) ".txt" else ".srt"), code)
    }

    private fun openPicker(intent: Intent, code: Int) {
        runCatching { startActivityForResult(intent, code) }.onFailure { status.text = "找不到系统文件选择器" }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK || uri.scheme != "content" || job != null) return
        when (code) {
            MODEL -> work("校验模型…", "导入失败，请检查语言、文件版本和可用空间") { task ->
                requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                    model.install(dir, input, task::check, modelProgress(task))
                }
                "模型已校验，可以开始转写"
            }
            MEDIA -> {
                if (cues.isEmpty()) recognize(uri) else AlertDialog.Builder(this)
                    .setTitle("开始新的转写？").setMessage("未导出的当前结果将被替换。")
                    .setNegativeButton("取消", null).setPositiveButton("开始") { _, _ -> recognize(uri) }.show()
            }
            SRT, TXT -> work("正在导出…", "导出失败，请检查目标位置") {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8)
                    .use { writer -> writeSubtitles(writer, cues, code == TXT) }
                "已导出 ${cues.size} 条" + if (code == SRT) "字幕" else "文本"
            }
        }
    }

    private fun modelProgress(task: SpeechJob): (Int) -> Unit {
        var last = -1
        return { percent ->
            if (percent != last) {
                last = percent
                progress(task, "准备模型  $percent%", percent)
            }
        }
    }
    private fun download() {
        AlertDialog.Builder(this).setTitle("下载${model.name}模型？")
            .setMessage("将从 GitHub 下载约 ${model.downloadMb} MB。若连接不稳定，可改用本地导入。")
            .setNegativeButton("取消", null).setPositiveButton("下载") { _, _ ->
                work("正在连接 GitHub…", "下载失败，请检查网络或从本地导入") { task ->
                    model.download(dir, task, modelProgress(task))
                    "模型已校验，可以开始转写"
                }
            }.show()
    }

    private fun recognize(uri: Uri) {
        cues.clear()
        activeCue = -1
        if (preview == null) {
            preview = MediaPreview(this, cues) { index ->
                activeCue = index
                rows.notifyDataSetChanged()
            }
            body.addView(preview, 0)
            layoutPreview()
        }
        preview?.open(uri)
        fileName = "TinyASR-${model.code}-${System.currentTimeMillis()}"
        work("正在载入模型…", "无法完成转写，请检查音轨格式和可用内存") { task ->
            var durationMs = 0L
            transcribe(applicationContext, model, uri, task, progress = { elapsed, total ->
                durationMs = total
                val percent = if (total <= 0) null else minOf(99, (elapsed * 100 / total).toInt())
                val time = String.format(Locale.ROOT, "%02d:%02d:%02d", elapsed / 3600000,
                    elapsed / 60000 % 60, elapsed / 1000 % 60)
                progress(task, "已读取 $time" + (percent?.let { "  ·  $it%" } ?: ""), percent)
            }, onDecoded = {
                progress(task, "音频已读完，正在识别末段语音…", null)
            }) { cue ->
                runOnUiThread {
                    if (job === task && !task.cancelled) {
                        if (model.code == "ja") cues.holdShortCueUntil(cue.startMs)
                        cues.add(cue)
                        preview?.refresh()
                        rows.notifyDataSetChanged()
                    }
                }
            }
            if (model.code == "ja") runOnUiThread {
                if (job === task && !task.cancelled) cues.holdShortCueUntil(durationMs)
            }
            null
        }
    }

    private fun progress(task: SpeechJob, text: String, percent: Int?) = runOnUiThread {
        if (job === task && !task.cancelled) {
            status.text = text
            bar.isIndeterminate = percent == null
            if (percent != null) bar.progress = percent
        }
    }

    private fun work(note: String, error: String, body: (SpeechJob) -> String?) {
        if (job != null) return
        val task = SpeechJob()
        job = task
        render(note)
        worker.execute {
            val message = try { body(task) }
            catch (failure: SpeechFailure) { failure.message }
            catch (_: Exception) { error }
            runOnUiThread {
                if (job === task) {
                    job = null
                    preview?.completed()
                    render(when {
                        task.cancelled -> "任务已取消"
                        message != null -> message
                        cues.isEmpty() -> "没有识别到语音，请核对语言和音量"
                        else -> "转写完成。离开此页前请导出结果。"
                    })
                }
            }
        }
    }

    override fun onBackPressed() {
        if (job == null && cues.isEmpty()) return finish()
        preview?.stopPlayback()
        AlertDialog.Builder(this).setTitle("离开转写页？")
            .setMessage("进行中的任务会停止，未导出的结果会清除。")
            .setNegativeButton("留在此页", null).setPositiveButton("离开") { _, _ -> finish() }.show()
    }
    override fun onPause() {
        preview?.stopPlayback()
        super.onPause()
    }

    override fun onDestroy() {
        preview?.dispose()
        preview = null
        job?.cancel()
        job = null
        worker.shutdownNow()
        super.onDestroy()
    }
}
