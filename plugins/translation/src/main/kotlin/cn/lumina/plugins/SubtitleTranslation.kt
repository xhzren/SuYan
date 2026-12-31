package cn.lumina.plugins

import cn.lumina.plugin.*

fun subtitleTranslation() = Plugin(
    id = "subtitle.translation", title = "离线字幕翻译", version = "1.0",
    description = "搭配 TinyASR，为内置播放器提供双语字幕。支持中、日、英互译，需单独安装翻译模型。",
    capabilities = setOf(Capability.TRANSLATE)
) { input ->
    val options = TranslationOptions.read(input.options)
    listOf(
        Item.Button("翻译模型", "HY-MT1.5 · 约 1.06 GiB · 下载或导入", Command.Open(Capability.TRANSLATE), true),
        Item.Choice("字幕显示", "mode", TranslationOptions.Mode.entries.map { it.title }, options.mode.ordinal),
        Item.Choice("译成", "target", listOf("简体中文", "英语", "日语"), options.target.ordinal),
        Item.Note("先在 TinyASR 中选好音轨语言，再在播放器里打开 CC。长按 CC 可调整翻译。音轨与目标语言相同时只显示原文。"),
        Item.Note("翻译完成前显示原文，播放不会暂停。字幕只用于观看。模型在本机运行，可能增加耗电。")
    )
}
