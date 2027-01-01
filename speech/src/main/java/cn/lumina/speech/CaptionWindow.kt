package cn.lumina.speech

/** A 12s part plus 2s of context on both sides fits one Japanese gain-analysis window. */
internal const val PART_MS = 12_000L
private const val CONTEXT_MS = 2_000L

internal data class CaptionWindow(val part: Long) {
    val startMs = (part * PART_MS - CONTEXT_MS).coerceAtLeast(0)
    val endMs = (part + 1) * PART_MS + CONTEXT_MS
    val startUs = startMs * 1000
    val endUs = endMs * 1000

    // Extractors may seek to an earlier sync packet. Clip decoded samples, not compressed packets.
    fun cut(ptsUs: Long, sampleRate: Int, frames: Int): IntRange {
        fun offset(t: Long) = (((t - ptsUs).coerceAtLeast(0) * sampleRate + 999999) / 1000000)
            .coerceAtMost(frames.toLong()).toInt()
        return offset(startUs) until offset(endUs)
    }
}

data class CaptionInfo(val audioTrack: Int, val lines: Int, val nextMs: Long?)

/** Kept for one source and language only. Cached silence is distinct from a pending part. */
internal class CaptionTimeline {
    private data class Part(val cues: List<Cue>, val audioTrack: Int)
    private val parts = LinkedHashMap<Long, Part>(8, 0.75f, true)
    private val partial = ArrayList<Cue>()
    private var pending: CaptionWindow? = null
    private var current = 0L

    fun update(ms: Long, duration: Long): CaptionWindow? {
        current = ms.coerceAtLeast(0) / PART_MS
        val target = when {
            current !in parts -> current
            duration > (current + 1) * PART_MS && current + 1 !in parts -> current + 1
            else -> null
        }
        if (pending?.part != target) {
            partial.clear()
            pending = target?.let(::CaptionWindow)
        }
        return pending
    }

    // SubRip emits complete utterances while later audio is still being recognized.
    // A partial list can prove an active line, never a silent interval or a cache hit.
    fun preview(window: CaptionWindow, cue: Cue) {
        if (pending === window) partial.add(cue)
    }

    fun complete(window: CaptionWindow, cues: List<Cue>, audioTrack: Int = 0): Boolean {
        if (window !== pending) return false
        pending = null
        partial.clear()
        parts[window.part] = Part(cues, audioTrack)
        if (parts.size > 6) parts.remove(parts.keys.first())
        return true
    }

    // Never include the context padding twice, or replay expired text after a seek.
    fun upcoming(ms: Long, joinJapanese: Boolean = false): List<String> {
        val first = ms.coerceAtLeast(0) / PART_MS
        val result = ArrayList<String>(6)
        for (part in first..first + 1) {
            val cues = parts[part]?.cues ?: break
            val offset = (part * PART_MS - CONTEXT_MS).coerceAtLeast(0)
            val from = part * PART_MS
            val until = from + PART_MS
            var i = 0
            while (i < cues.size) {
                val cue = cues[i++]
                if (offset + cue.endMs <= from) continue
                if (offset + cue.startMs >= until) break
                var phrase = cue.text
                var last = cue
                // Group by source time, not playhead. Seeking into the second half must
                // give the same translation. The original cue still owns visibility.
                while (joinJapanese && i < cues.size && phrase.last() !in "。？！?!．.…」』") {
                    val next = cues[i]
                    if (offset + next.startMs >= until || next.startMs - last.endMs > 350 ||
                        next.endMs - cue.startMs > 9000 || phrase.length + next.text.length > 64) break
                    phrase += next.text
                    last = next
                    i++
                }
                if (offset + last.endMs <= ms) continue
                if (phrase !in result) result.add(phrase)
                if (result.size == 6) return result
            }
        }
        return result
    }

    // Each side owns its half-open interval. Never append a late result to another seek.
    fun text(ms: Long): String? {
        val part = ms.coerceAtLeast(0) / PART_MS
        val offset = (part * PART_MS - CONTEXT_MS).coerceAtLeast(0)
        val cues = parts[part]?.cues
        if (cues != null) return cues.getOrNull(cues.activeCue(ms - offset))?.text.orEmpty()
        if (pending?.part != part) return null
        partial.getOrNull(partial.activeCue(ms - offset))?.let { return it.text }
        // A completed preceding window also contains up to two seconds of real audio.
        if (part == 0L || ms - part * PART_MS >= CONTEXT_MS) return null
        val previous = parts[part - 1]?.cues ?: return null
        return previous.getOrNull(previous.activeCue(ms - CaptionWindow(part - 1).startMs))?.text
    }

    fun info(ms: Long): CaptionInfo? {
        val part = ms.coerceAtLeast(0) / PART_MS
        val result = parts[part] ?: return null
        val offset = CaptionWindow(part).startMs
        val boundary = (part + 1) * PART_MS
        val count = result.cues.count { offset + it.startMs < boundary && offset + it.endMs > part * PART_MS }
        val next = result.cues.firstOrNull { offset + it.startMs in (ms + 1) until boundary }
        return CaptionInfo(result.audioTrack + 1, count, next?.let { offset + it.startMs })
    }
}
