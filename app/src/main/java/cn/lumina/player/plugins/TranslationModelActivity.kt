package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.ProgressBar
import cn.lumina.translation.TranslationModel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

internal val Context.translationDir get() = File(noBackupFilesDir, "subtitle-mt")
internal val Context.supportsTranslation get() = Build.VERSION.SDK_INT >= 28 &&
    File(applicationInfo.nativeLibraryDir, "libsubtitle_mt.so").canExecute()

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class TranslationModelActivity : Activity() {
    @Volatile private var cancelled = false
    private var busy = false
    private val model = TranslationModel

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        render()
    }

    private fun page() = pluginLayout().let { root ->
        root.pluginBar("翻译模型", ::onBackPressed)
        root.pageList().apply {
            groupTitle("HY-MT1.5  ·  1.8B  ·  Q4_K_M")
            noteLine("模型约 1.06 GiB。翻译在本机完成，字幕和视频不会发送到模型网站。", 14, paper)
            gap(18)
        }
    }

    private fun render(message: String? = null) {
        val list = page()
        val ready = model.ready(translationDir)
        list.noteLine(message ?: if (ready) "已安装，打开播放器 CC 即可使用。" else "尚未安装", 15, accent)
        list.gap(16)
        if (!supportsTranslation) {
            list.noteLine("翻译需要 Android 9 及以上的 64 位 ARM 设备。仍可使用原文字幕。")
            return
        }
        if (ready) {
            list.option("settings", "移除模型", "释放约 1.06 GiB，保留插件设置") {
                AlertDialog.Builder(this).setTitle("移除本机翻译模型？")
                    .setMessage("重新使用翻译时需要再次安装模型。TinyASR 语音模型不受影响。")
                    .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ ->
                        render(if (File(translationDir, model.FILE).delete()) "已移除" else "无法移除，请稍后重试")
                    }.show()
            }
        } else {
            list.option("link", "从模型仓库下载", "Hugging Face · 建议使用 Wi-Fi", true) { confirm(false) }
            list.option("folder", "导入本地 GGUF", "选择已下载的官方 Q4_K_M 文件") { confirm(true) }
        }
        list.gap(12)
        list.noteLine(model.FILE + "\n安装时校验文件大小和 SHA-256。请保持此页打开，取消后需要重新开始。")
        list.gap(16)
        list.option("link", "查看模型许可", "Tencent HY Community License") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(model.LICENSE))) }
                .onFailure { render("无法打开浏览器，请查阅项目使用说明中的许可链接") }
        }
        list.option("folder", "离线查看许可与使用限制", "许可第 5 条及附录 A") {
            val text = listOf("Notice", "License").joinToString("\n\n") { name ->
                assets.open("licenses/hy-mt/$name.txt").bufferedReader().use { it.readText() }
            }
            AlertDialog.Builder(this).setTitle("模型许可与声明").setMessage(text)
                .setPositiveButton("关闭", null).show()
        }
        list.noteLine("本机翻译由映柔（xhzren/SuYan）提供。腾讯与本项目无关联，未赞助或背书本项目。许可不适用于欧盟、英国和韩国。")
    }

    private fun confirm(local: Boolean) {
        AlertDialog.Builder(this).setTitle(if (local) "导入本地模型？" else "下载约 1.06 GiB？")
            .setMessage("请先阅读模型许可，包括第 5 条和附录 A。许可不适用于欧盟、英国和韩国。继续即表示同意许可和使用限制。建议预留至少 1.2 GiB 可用空间。")
            .setNegativeButton("取消", null).setPositiveButton("符合许可并继续") { _, _ ->
                if (local) {
                    runCatching {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)
                    }.onFailure { render("无法打开文件选择器") }
                } else install(null)
            }.show()
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == PICK && result == RESULT_OK) data?.data?.let(::install)
    }

    private fun install(uri: Uri?) {
        if (!supportsTranslation || busy) return
        if (!installing.compareAndSet(false, true)) return render("上一次操作仍在结束，请稍后重试")
        cancelled = false
        busy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val list = page()
        val label = list.put(label("正在准备…", 16, accent, true), F, 50)
        val progress = list.put(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal), F, 16)
        list.gap(16)
        list.option("back", "取消安装") { cancelled = true; label.text = "正在取消…" }
        val action = if (uri == null) "下载" else "导入"
        Thread({
            val result = try {
                translationDir.mkdirs()
                translationDir.listFiles()?.filter { it.name.startsWith("import-") && it.name.endsWith(".partial") }
                    ?.forEach { it.delete() }
                var last = -1
                fun copy(input: InputStream) {
                    model.install(translationDir, input) { percent ->
                        if (cancelled) throw CancellationException()
                        if (last != percent) {
                            last = percent
                            runOnUiThread {
                                if (!cancelled) {
                                    progress.progress = percent
                                    label.text = "$action 并校验  ·  $percent%"
                                }
                            }
                        }
                    }
                }
                if (uri == null) download(::copy)
                else (contentResolver.openInputStream(uri) ?: throw IOException()).use(::copy)
                "模型安装成功，返回播放器开启 CC 即可使用。"
            } catch (_: IllegalArgumentException) {
                "校验失败，请选择完整的官方 Q4_K_M 文件。"
            } catch (_: Exception) {
                if (cancelled) "已取消安装" else "$action 失败，请检查空间和网络，或尝试导入本地文件。"
            } finally {
                installing.set(false)
            }
            runOnUiThread {
                busy = false
                if (!isFinishing && !isDestroyed) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    render(result)
                }
            }
        }, "Install subtitle model").start()
    }

    private fun download(copy: (InputStream) -> Unit) {
        var url = URL(model.URL)
        repeat(5) {
            if (cancelled) throw CancellationException()
            require(url.protocol == "https")
            val conn = url.openConnection() as HttpsURLConnection
            try {
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept-Encoding", "identity")
                when (conn.responseCode) {
                    200 -> { conn.inputStream.use(copy); return }
                    301, 302, 303, 307, 308 -> url = URL(url, conn.getHeaderField("Location") ?: throw IOException())
                    else -> throw IOException()
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException()
    }

    override fun onBackPressed() {
        if (!busy) super.onBackPressed()
        else AlertDialog.Builder(this).setTitle("取消安装并返回？").setMessage("已传输的部分不会保留。")
            .setNegativeButton("继续安装", null).setPositiveButton("取消安装") { _, _ -> finish() }.show()
    }

    override fun onDestroy() {
        cancelled = true
        super.onDestroy()
    }

    private companion object {
        const val PICK = 537
        val installing = AtomicBoolean()
    }
}
