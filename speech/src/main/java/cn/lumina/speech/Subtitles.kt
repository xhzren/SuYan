package cn.lumina.speech

import java.io.BufferedReader
import java.io.Writer
import java.util.Locale

private val interval = Regex("""(\d{2,}):([0-5]\d):([0-5]\d),(\d{3}) --> (\d{2,}):([0-5]\d):([0-5]\d),(\d{3})""")
private fun List<String>.stamp(i: Int): Long {
    val hours = this[i].toLong()
    require(hours <= 999999)
    return ((hours * 60 + this[i + 1].toInt()) * 60 + this[i + 2].toInt()) * 1000 + this[i + 3].toInt()
}

internal data class Cue(val timing: String, val text: String) {
    val startMs: Long
    val endMs: Long
    init {
        val parts = requireNotNull(interval.matchEntire(timing)).groupValues
        startMs = parts.stamp(1)
        endMs = parts.stamp(5)
        require(endMs > startMs && text.isNotBlank())
    }
}

/** A short interjection may have just one 40 ms token. Hold it only in a known gap. */
internal fun MutableList<Cue>.holdShortCueUntil(limitMs: Long) {
    val last = lastOrNull() ?: return
    val end = minOf(last.startMs + 800, limitMs)
    if (end <= last.endMs) return
    val stamp = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
        end / 3600000, end / 60000 % 60, end / 1000 % 60, end % 1000)
    this[lastIndex] = last.copy(timing = last.timing.substringBefore(" --> ") + " --> " + stamp)
}

/** The preview and the exported SRT share half-open intervals, including after seeks. */
internal fun List<Cue>.activeCue(ms: Long): Int {
    val hit = binarySearchBy(ms) { it.startMs }
    val i = if (hit >= 0) hit else -hit - 2
    return if (i >= 0 && ms < this[i].endMs) i else -1
}

internal fun List<Cue>.waitingForCue(ms: Long, transcribing: Boolean, follow: Boolean): Boolean =
    follow && transcribing && (isEmpty() || ms >= last().endMs)

internal fun readSubtitles(reader: BufferedReader, emit: (Cue) -> Unit) {
    var index = 1
    var end = 0L
    while (true) {
        val number = reader.readLine() ?: break
        require(number.toInt() == index++)
        val cue = Cue(requireNotNull(reader.readLine()), requireNotNull(reader.readLine()))
        require(cue.startMs >= end && reader.readLine() == "")
        end = cue.endMs
        emit(cue)
    }
}

internal fun writeSubtitles(writer: Writer, cues: List<Cue>, textOnly: Boolean) {
    for ((i, cue) in cues.withIndex()) {
        if (!textOnly) writer.write("${i + 1}\r\n${cue.timing}\r\n")
        writer.write(cue.text + if (textOnly) "\r\n" else "\r\n\r\n")
    }
}
