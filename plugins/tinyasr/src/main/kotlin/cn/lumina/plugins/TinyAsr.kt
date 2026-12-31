package cn.lumina.plugins

import cn.lumina.plugin.*

fun tinyAsr() = Plugin(
    id = "tinyasr", title = "TinyASR 语音转写", version = "1.1",
    description = "为美颜播放器添加 CC 字幕开关，支持中文、英语和日语。也可单独转写并导出字幕。",
    capabilities = setOf(Capability.TRANSCRIBE, Capability.PLAYER_CAPTIONS)
) { input ->
    val languages = Command.Language.entries
    val choice = (input.options["language"] ?: 0).coerceIn(languages.indices)
    val lang = languages[choice]
    listOf(
        Item.Choice("音轨语言", "language", languages.map { it.title }, choice),
        Item.PlayerCaptions("captions", lang, input.options["captions"] == 1),
        Item.Note("本地视频沿用此开关。播放时点 CC 切换，长按可切换语言。网络直链需单独开启。识别期间视频照常播放。"),
        Item.Heading("离线转写"),
        Item.Button("转写与模型管理", lang.title + "  ·  本地视频或音频 → SRT / TXT",
            Command.Transcribe(lang), primary = true),
        Item.Note("首次使用可下载或导入语言模型。转写时不上传文件，无需麦克风权限。")
    )
}
