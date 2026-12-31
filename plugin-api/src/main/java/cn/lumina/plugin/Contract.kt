package cn.lumina.plugin

const val API_VERSION = 1

/** Stable feature names. STATUS is read-only and never authorizes navigation. */
enum class Capability {
    STATUS, BEAUTY, STREAM, LOCAL, PLAYER, ROLES, OVERLAY, BUFFER, CAPTURE, DEBUG, TRANSCRIBE, PLAYER_CAPTIONS, TRANSLATE
}

data class Status(val style: String, val amount: Int, val enabled: Boolean,
                  val sharing: Boolean, val bufferSeconds: Int)

/** A snapshot taken only for an enabled page. No Context, player, URI or face data. */
data class Inputs(val options: Map<String, Int>, val styles: List<String>, val status: Status?)

sealed interface Command {
    val capability: Capability

    data class Open(override val capability: Capability) : Command {
        init { require(capability !in setOf(Capability.STATUS, Capability.BEAUTY, Capability.STREAM, Capability.TRANSCRIBE, Capability.PLAYER_CAPTIONS)) }
    }
    /** Null asks the user for a URL in the host. */
    data class Stream(val url: String? = null) : Command {
        override val capability = Capability.STREAM
    }
    enum class Language(val code: String, val title: String) {
        CHINESE("zh-Hans", "中文"), ENGLISH("en", "英语"), JAPANESE("ja", "日语")
    }
    data class Transcribe(val language: Language) : Command {
        override val capability = Capability.TRANSCRIBE
    }
    data class Recipe(val style: String, val amount: Int, val values: Map<String, Int> = emptyMap()) : Command {
        override val capability = Capability.BEAUTY
    }
}

/** Pure page descriptions. Only the host renders widgets, stores options and dispatches calls. */
sealed interface Item {
    data class Note(val text: String) : Item
    data class Heading(val title: String) : Item
    /** A declarative player contribution. The host retains the source and playback clock. */
    data class PlayerCaptions(val key: String, val language: Command.Language, val enabled: Boolean,
                              val languageKey: String = "language") : Item
    data class Choice(val title: String, val key: String, val items: List<String>, val selected: Int) : Item
    data class Slider(val title: String, val key: String, val value: Int, val range: IntRange = 0..100) : Item
    data class Button(val title: String, val detail: String, val command: Command, val primary: Boolean = false) : Item
}

data class Plugin(
    val id: String,
    val title: String,
    val description: String,
    val version: String,
    val capabilities: Set<Capability> = emptySet(),
    val api: Int = API_VERSION,
    val page: (Inputs) -> List<Item>
)

/** Translation is opt-in by plugin grant. The extension never receives subtitle text. */
data class TranslationOptions(val mode: Mode, val target: Command.Language) {
    enum class Mode(val title: String) { ORIGINAL("仅原文"), BOTH("双语"), TRANSLATED("仅译文") }

    companion object {
        fun read(values: Map<String, Int>) = TranslationOptions(
            Mode.entries.getOrNull(values["mode"] ?: Mode.BOTH.ordinal) ?: Mode.ORIGINAL,
            Command.Language.entries.getOrNull(values["target"] ?: 0) ?: Command.Language.CHINESE
        )
    }
}
