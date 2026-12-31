package cn.lumina.translation

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object TranslationModel {
    const val FILE = "HY-MT1.5-1.8B-Q4_K_M.gguf"
    const val SIZE = 1133080512L
    private const val DIGEST = "4383ac0c3c8e476de98ff979c2a3f069f8c4fb385e7860cf2d28da896cc477c7"
    private const val REPO = "https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF"
    private const val REV = "265b2e615a7dc9b06c435dc878829ad99a512ba2"
    const val URL = "$REPO/resolve/$REV/$FILE"
    const val LICENSE = "$REPO/blob/$REV/License.txt"

    fun ready(dir: File) = File(dir, FILE).length() == SIZE
    fun install(dir: File, input: InputStream, progress: (Int) -> Unit) =
        verifiedCopy(input, File(dir, FILE), SIZE, DIGEST, progress)

    internal fun verifiedCopy(input: InputStream, dest: File, size: Long, sha: String, progress: (Int) -> Unit) {
        val dir = requireNotNull(dest.parentFile)
        dir.mkdirs()
        val tmp = File.createTempFile("import-", ".partial", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val bytes = ByteArray(256 * 1024)
            tmp.outputStream().buffered().use { out ->
                while (true) {
                    val n = input.read(bytes)
                    if (n < 0) break
                    written += n
                    require(written <= size)
                    digest.update(bytes, 0, n)
                    out.write(bytes, 0, n)
                    progress((written * 100 / size).toInt().coerceAtMost(99))
                }
            }
            require(written == size && digest.digest().joinToString("") { "%02x".format(it) } == sha)
            progress(100)
            check(tmp.renameTo(dest))
        } finally {
            tmp.delete()
        }
    }
}
