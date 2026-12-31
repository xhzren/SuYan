package cn.lumina.speech

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One foreground playback session. Only the app's adapter sees the player. */
class PlaybackCaptions(
    context: Context, language: String, private val source: Uri,
    private val failure: (String) -> Unit
) : AutoCloseable {
    private val app = context.applicationContext
    private val model = languages.single { it.code == language }
    private val main = Handler(Looper.getMainLooper())
    private val timeline = CaptionTimeline()
    private var task: SpeechJob? = null
    private var active: CaptionWindow? = null
    private var closed = false
    private var failedPrefetch: Long? = null
    private var position = 0L

    companion object {
        fun installed(context: Context, language: String) =
            languages.single { it.code == language }.ready(File(context.noBackupFilesDir, "tinyasr"))

        // A succession of seeks or switches must not launch parallel models.
        private val queue = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue())
    }

    /** Main thread. Null means pending. An empty string is an actual silence interval. */
    fun at(positionMs: Long, durationMs: Long): String? {
        if (closed) return ""
        position = positionMs.coerceAtLeast(0)
        val wanted = timeline.update(position, durationMs)
        if (wanted !== active) {
            task?.cancel()
            task = null
            active = wanted
            if (wanted != null) start(wanted)
        } else if (wanted != null && failedPrefetch == wanted.part && position / PART_MS == wanted.part) {
            failedPrefetch = null
            start(wanted)
        }
        return timeline.text(position)
    }

    fun upcoming(): List<String> = if (closed) emptyList() else timeline.upcoming(position, joinJapanese = model.code == "ja")

    private fun start(window: CaptionWindow) {
        val job = SpeechJob()
        task = job
        queue.execute {
            if (job.cancelled) return@execute
            val cues = ArrayList<Cue>()
            val error = try {
                transcribe(app, model, source, job, { _, _ -> }, {}, window) { cue ->
                    if (model.code == "ja") cues.holdShortCueUntil(cue.startMs)
                    cues.add(cue)
                }
                if (model.code == "ja") cues.holdShortCueUntil(window.endMs - window.startMs)
                null
            } catch (e: SpeechFailure) {
                e.message ?: "无法识别此音轨"
            } catch (_: Exception) {
                "字幕无法读取此音轨，请检查文件、网络或解码支持"
            }
            main.post {
                if (closed || task !== job || job.cancelled) return@post
                task = null
                when {
                    error == null -> {
                        timeline.complete(window, cues)
                        active = null
                    }
                    position / PART_MS != window.part -> failedPrefetch = window.part
                    else -> {
                        close()
                        failure(error)
                    }
                }
            }
        }
    }

    override fun close() {
        closed = true
        task?.cancel()
        task = null
    }
}
