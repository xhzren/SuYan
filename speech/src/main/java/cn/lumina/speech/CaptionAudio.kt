package cn.lumina.speech

/** Indices here count audio tracks only, never video/subtitle tracks. */
internal data class CaptionAudio(val selected: Int, val count: Int) {
    fun resolve(defaults: List<Boolean>): Int = when {
        defaults.isEmpty() -> -1
        count == defaults.size && selected in defaults.indices -> selected
        else -> defaults.indexOf(true).coerceAtLeast(0)
    }
}
