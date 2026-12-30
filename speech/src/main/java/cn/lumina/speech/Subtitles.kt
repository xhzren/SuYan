package cn.lumina.speech

import java.io.BufferedReader
import java.io.Writer

internal data class Cue(val timing: String, val text: String)

internal fun readSubtitles(reader: BufferedReader, emit: (Cue) -> Unit) {
    val stamp = """\d{2,}:\d{2}:\d{2},\d{3}"""
    val range = Regex("$stamp --> $stamp")
    var index = 1
    while (true) {
        val number = reader.readLine() ?: break
        require(number.toInt() == index++)
        val times = requireNotNull(reader.readLine())
        val line = requireNotNull(reader.readLine())
        require(range.matches(times) && line.isNotBlank() && reader.readLine() == "")
        emit(Cue(times, line))
    }
}

internal fun writeSubtitles(writer: Writer, cues: List<Cue>, textOnly: Boolean) {
    for ((i, cue) in cues.withIndex()) {
        if (!textOnly) writer.write("${i + 1}\r\n${cue.timing}\r\n")
        writer.write(cue.text + if (textOnly) "\r\n" else "\r\n\r\n")
    }
}
