package cn.lumina.plugins

import cn.lumina.plugin.*

private data class Scene(val name: String, val base: String, val hint: String,
                         val smooth: Int, val light: Int, val detail: Int)

fun sceneRecipes() = Plugin(
    id = "scene.recipes", title = "场景配方", version = "1.0",
    description = "按光线和拍摄距离调整风格，确认后用于播放。",
    capabilities = setOf(Capability.BEAUTY)
) { input ->
    val scenes = listOf(
        Scene("日光近景", "原生", "保留皮肤细节，减少近距离提亮。", 38, 22, 32),
        Scene("室内暖光", "冻龄", "增强提亮，适合偏暗的室内画面。", 52, 48, 25),
        Scene("远景人像", "经典", "减弱磨皮，适当增强细节。", 28, 30, 42)
    ).filter { it.base in input.styles }
    if (scenes.isEmpty()) listOf(Item.Note("未找到适配的内置风格")) else {
        val index = (input.options["scene"] ?: 0).coerceIn(scenes.indices)
        val scene = scenes[index]
        val amount = (input.options["amount"] ?: 80).coerceIn(0, 100)
        val knobs = mapOf("SMOOTH" to scene.smooth, "LIGHT" to scene.light, "DETAIL" to scene.detail)
        listOf(
            Item.Choice("选择场景", "scene", scenes.map { it.name }, index),
            Item.Note(scene.hint),
            Item.Heading("基础风格 · " + scene.base),
            Item.Note("磨皮 ${scene.smooth}　美白 ${scene.light}　清晰 ${scene.detail}"),
            Item.Slider("总强度", "amount", amount),
            Item.Button("查看并应用配方", "确认前不会修改播放器的美颜设置",
                Command.Recipe(scene.base, amount, knobs), primary = true)
        )
    }
}
