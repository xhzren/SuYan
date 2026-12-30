package cn.lumina.speech

import java.io.*
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

internal const val REVISION = "8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0"

internal data class Model(val code: String, val name: String, val file: String,
                          val downloadMb: Int, val bytes: Int, val sha256: String) {
    val url get() = "https://raw.githubusercontent.com/dkaraush/tinyasr/$REVISION/models/$file.gz"

    fun ready(dir: File) = File(dir, file).length() == bytes.toLong()

    // Only a verified file is ever renamed into the model directory.
    fun install(dir: File, source: InputStream, check: () -> Unit, progress: (Int) -> Unit): File {
        dir.mkdirs()
        val target = File(dir, file)
        val tmp = File.createTempFile("asr-", ".part", dir)
        try {
            val input = source.buffered(65536)
            input.mark(2)
            val gzip = input.read() == 0x1f && input.read() == 0x8b
            input.reset()
            val hash = MessageDigest.getInstance("SHA-256")
            var written = 0
            (if (gzip) GZIPInputStream(input, 65536) else input).use { stream ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(65536)
                    while (true) {
                        check()
                        val n = stream.read(buf)
                        if (n < 0) break
                        written += n
                        require(written <= bytes)
                        hash.update(buf, 0, n)
                        output.write(buf, 0, n)
                        progress((written * 100L / bytes).toInt())
                    }
                    output.fd.sync()
                }
            }
            require(written == bytes && hash.digest().joinToString("") { "%02x".format(it) } == sha256)
            check()
            if (!tmp.renameTo(target)) throw IOException("model storage")
            return target
        } finally {
            tmp.delete()
        }
    }

    fun download(dir: File, job: SpeechJob, progress: (Int) -> Unit) {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.useCaches = false
            job.check()
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { install(dir, it, job::check, progress) }
        } finally {
            connection.disconnect()
        }
    }
}

internal val languages = listOf(
    Model("zh-Hans", "中文", "zh.tzf", 36, 49852403, "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd"),
    Model("en", "英语", "en-ru-uk.tzf", 32, 38257705, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
    Model("ja", "日语", "ja.tzf", 37, 43302166, "a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8")
)
internal val vad = Model("", "语音检测", "silero_vad.onnx", 2, 2204103,
    "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")

internal class SpeechJob {
    @Volatile var cancelled = false
        private set
    @Volatile var process: Process? = null
    fun check() {
        if (cancelled) throw CancellationException()
    }
    fun cancel() {
        cancelled = true
        process?.destroyForcibly()
    }
}
