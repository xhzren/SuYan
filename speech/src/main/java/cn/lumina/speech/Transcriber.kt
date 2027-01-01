package cn.lumina.speech

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.FutureTask

internal class SpeechFailure(message: String) : Exception(message)

internal fun transcribe(context: Context, model: Model, file: Uri, job: SpeechJob,
                        progress: (Long, Long) -> Unit, onDecoded: () -> Unit,
                        window: CaptionWindow? = null, audio: CaptionAudio? = null,
                        emit: (Cue) -> Unit): Int {
    val dir = File(context.noBackupFilesDir, "tinyasr")
    if (!model.ready(dir)) throw SpeechFailure("请先下载或导入对应的语言模型")
    if (!vad.ready(dir)) {
        context.assets.open("tinyasr/${vad.file}").use { vad.install(dir, it, job::check) {} }
    }
    job.check()
    val executable = File(context.applicationInfo.nativeLibraryDir, "libtinyasr_srt.so")
    if (!executable.canExecute()) throw SpeechFailure("当前设备不支持此版本的 TinyASR 引擎")
    // The independent CLI reads standard PCM from stdin and emits SubRip on stdout.
    // Drain in parallel so a long recording can never deadlock on a full output pipe.
    val process = ProcessBuilder(executable.path, File(dir, model.file).path, File(dir, vad.file).path, model.code)
        .redirectError(File("/dev/null")).start()
    job.process = process
    val reader = FutureTask {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { readSubtitles(it, emit) }
        } catch (error: Exception) {
            process.destroyForcibly()
            throw error
        }
    }
    try {
        Thread(reader, "SubRip reader").start()
        job.check()
        val ordinal = process.outputStream.buffered(32000).use {
            decodeAudio(context, file, it, job, progress, window, audio)
        }
        // The decoder may finish well before the recognizer flushes its final segment.
        job.check()
        onDecoded()
        val exit = process.waitFor()
        job.check()
        if (exit != 0) throw SpeechFailure("识别引擎已停止，请检查可用内存或重新导入模型")
        reader.get()
        return ordinal
    } finally {
        if (process.isAlive) process.destroyForcibly()
        job.process = null
        reader.cancel(true)
    }
}
