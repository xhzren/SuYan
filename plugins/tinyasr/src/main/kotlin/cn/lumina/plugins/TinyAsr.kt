package cn.lumina.plugins

import cn.lumina.plugin.*

fun tinyAsr() = Plugin(
    id = "tinyasr", title = "TinyASR 语音转写", version = "1.0",
    description = "识别本地音视频中的中文、英语或日语，边看边校对字幕，导出字幕和文本。",
    capabilities = setOf(Capability.TRANSCRIBE)
) { input ->
    val languages = Command.Language.entries
    val choice = (input.options["language"] ?: 0).coerceIn(languages.indices)
    val lang = languages[choice]
    listOf(
        Item.Choice("音轨语言", "language", languages.map { it.title }, choice),
        Item.Note("按说话人使用的语言选择。每次识别一种语言，保留原文。"),
        Item.Button("转写与模型管理", lang.title + "  ·  本地视频或音频 → SRT / TXT",
            Command.Transcribe(lang), primary = true),
        Item.Note("首次使用可下载或导入语言模型。转写时不上传文件，无需麦克风权限。")
    )
}
