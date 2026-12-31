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

/** Kept for one source and language only. Cached silence is distinct from a pending part. */
internal class CaptionTimeline {
    private val parts = LinkedHashMap<Long, List<Cue>>(8, 0.75f, true)
    private var pending: CaptionWindow? = null
    private var current = 0L

    fun update(ms: Long, duration: Long): CaptionWindow? {
        current = ms.coerceAtLeast(0) / PART_MS
        val target = when {
            current !in parts -> current
            duration > (current + 1) * PART_MS && current + 1 !in parts -> current + 1
            else -> null
        }
        if (pending?.part != target) pending = target?.let(::CaptionWindow)
        return pending
    }

    fun complete(window: CaptionWindow, cues: List<Cue>): Boolean {
        if (window !== pending) return false
        pending = null
        parts[window.part] = cues
        if (parts.size > 6) parts.remove(parts.keys.first())
        return true
    }

    // Never include the context padding twice, or replay expired text after a seek.
    fun upcoming(ms: Long, joinJapanese: Boolean = false): List<String> {
        val first = ms.coerceAtLeast(0) / PART_MS
        val result = ArrayList<String>(6)
        for (part in first..first + 1) {
            val cues = parts[part] ?: break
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
        val cues = parts[part] ?: return null
        val offset = (part * PART_MS - CONTEXT_MS).coerceAtLeast(0)
        return cues.getOrNull(cues.activeCue(ms - offset))?.text.orEmpty()
    }
}
