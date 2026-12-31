package cn.lumina.translation

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal interface Engine : AutoCloseable {
    fun translate(line: String): String
}

/** One session per source and language pair. Only text crosses the process boundary. */
class TranslationSession internal constructor(
    private val create: () -> Engine, private val failed: () -> Unit
) : AutoCloseable {
    constructor(libs: File, dir: File, source: String, target: String, failed: () -> Unit) :
        this({ LocalEngine(libs, dir, instruction(source, target)) }, failed)

    private val cache = LinkedHashMap<String, String>(96, 0.75f, true)
    private var pending: List<String> = emptyList()
    private var running = false
    private var closed = false
    private var engine: Engine? = null

    /** Called by the subtitle clock. Replace pending work on every seek, never wait for inference. */
    @Synchronized
    fun display(original: String, upcoming: List<String>, bilingual: Boolean): String {
        if (closed) return original
        pending = upcoming.take(6).filter { it.isNotBlank() && it.length <= 384 && it !in cache }
        if (!running && pending.isNotEmpty()) {
            running = true
            worker.execute(::drain)
        }
        if (original.isBlank()) return original
        // The first phrase covers the active cue. Adjacent Japanese fragments can
        // share one translation, but silence always remains empty.
        val phrase = upcoming.firstOrNull() ?: return original
        val translated = cache[phrase]?.takeIf { it.isNotBlank() && it != phrase } ?: return original
        return if (bilingual) "$original\n$translated" else translated
    }

    private fun drain() {
        try {
            while (true) {
                val input = synchronized(this) {
                    if (closed) return
                    pending.firstOrNull { it !in cache } ?: run { running = false; return }
                }
                val active = synchronized(this) { engine } ?: create().also { new ->
                    synchronized(this) {
                        if (closed) { new.close(); return }
                        engine = new
                    }
                }
                val output = active.translate(input)
                synchronized(this) {
                    if (closed) return
                    cache[input] = output
                    if (cache.size > 96) cache.remove(cache.keys.first())
                }
            }
        } catch (_: Exception) {
            if (shutdown()) failed()
        }
    }

    private fun shutdown(): Boolean {
        val current = synchronized(this) {
            if (closed) return false
            closed = true
            pending = emptyList()
            cache.clear()
            engine.also { engine = null }
        }
        current?.close()
        return true
    }

    override fun close() { shutdown() }

    companion object {
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "Subtitle translation").apply { isDaemon = true } }

        internal fun instruction(source: String, target: String): String {
            val names = mapOf("zh-Hans" to "简体中文", "ja" to "日语", "en" to "英语")
            require(source in names && target in names && source != target)
            val prompt = if (source == "zh-Hans" || target == "zh-Hans")
                "将以下文本翻译为${names.getValue(target)}，注意只需要输出翻译后的结果，不要额外解释："
            else "Translate the following segment into ${if (target == "ja") "Japanese" else "English"}, without additional explanation."
            return "<｜hy_User｜>$prompt\n\n"
        }
    }
}

private class LocalEngine(libs: File, dir: File, prompt: String) : Engine {
    private val process = ProcessBuilder(
        File(libs, "libsubtitle_mt.so").path, libs.path, File(dir, TranslationModel.FILE).path, prompt
    ).apply {
        environment()["LD_LIBRARY_PATH"] = libs.path
        redirectError(File("/dev/null"))
    }.start()
    private val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
    private val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)

    override fun translate(line: String): String {
        val timeout = timer.schedule({ close() }, 35, TimeUnit.SECONDS)
        try {
            writer.write(line.replace('\n', ' ').replace('\r', ' ').replace('\u0000', ' '))
            writer.newLine()
            writer.flush()
            val result = checkNotNull(reader.readLine()).trim()
            return result.takeIf { it.length <= maxOf(64, line.length * 5) }.orEmpty()
        } finally {
            timeout.cancel(false)
        }
    }

    override fun close() { process.destroyForcibly() }

    companion object {
        private val timer = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "Translation timeout").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
