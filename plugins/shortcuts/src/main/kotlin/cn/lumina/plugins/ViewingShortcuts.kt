package cn.lumina.plugins

import cn.lumina.plugin.*
import cn.lumina.plugin.Capability.*

fun viewingShortcuts() = Plugin(
    id = "viewing.shortcuts", title = "观影快捷栏", version = "1.0",
    description = "查看播放设置，自选常用入口，快速开始观影。",
    capabilities = setOf(STATUS, PLAYER, LOCAL, STREAM, OVERLAY, ROLES, BUFFER, CAPTURE, DEBUG)
) { input ->
    val state = requireNotNull(input.status)
    val beauty = if (state.enabled) "${state.style} ${state.amount}%" else "美颜已关闭"
    val buffer = if (state.bufferSeconds == 0) "实时播放" else "缓冲 ${state.bufferSeconds} 秒"
    val sharing = if (state.sharing) "正在共享" else "未共享"
    val links = listOf(
        "打开本地视频" to Command.Open(LOCAL),
        "播放网络视频" to Command.Stream(),
        "悬浮美颜" to Command.Open(OVERLAY),
        "角色库" to Command.Open(ROLES),
        "播放器首页" to Command.Open(PLAYER),
        "播放缓冲" to Command.Open(BUFFER),
        "截图与延迟" to Command.Open(CAPTURE),
        "调试显示" to Command.Open(DEBUG)
    )
    val first = (input.options["pin"] ?: 0).coerceIn(links.indices)
    buildList {
        add(Item.Heading("播放器设置"))
        add(Item.Note("$beauty  ·  $buffer  ·  $sharing"))
        add(Item.Choice("置顶入口", "pin", links.map { it.first }, first))
        for (i in listOf(first) + links.indices.filter { it != first }) {
            val (name, command) = links[i]
            add(Item.Button(name, if (command is Command.Stream) "输入 HTTPS 视频直链" else "", command, i == first))
        }
    }
}
