# 映柔内置插件开发指南

[使用方法](README.md#插件中心) · [主工程构建](BUILD.md) · [验证记录](DEVELOPMENT.md#0280-内置插件中心)

接口版本为 1。映柔只有一个 APK。插件是编译时注册的 Kotlin 库，随主应用一起更新。在「设置 → 插件中心」按插件启用、打开、停用或重置。播放器主体和悬浮服务均不依赖插件运行时。应用级适配层在主页面进入前台时检查授权，仅为已授权的播放扩展创建页面描述。

## 模块与依赖

| 模块 | 职责 | 直接依赖的项目模块 |
| --- | --- | --- |
| [plugin-api](plugin-api/src/main/java/cn/lumina/plugin/Contract.kt) | 元信息、输入快照、页面元素与可请求的操作 | 无 |
| [plugin-host](plugin-host/src/main/java/cn/lumina/host/PluginRuntime.kt) | 检查声明、启停、页面生命周期、选项范围和操作权限 | plugin-api |
| [场景配方](plugins/recipes/src/main/kotlin/cn/lumina/plugins/SceneRecipes.kt) | 生成近景、室内、远景配方 | plugin-api |
| [观影快捷栏](plugins/shortcuts/src/main/kotlin/cn/lumina/plugins/ViewingShortcuts.kt) | 按快照显示状态，提供可置顶的入口 | plugin-api |
| [TinyASR 语音转写](plugins/tinyasr/src/main/kotlin/cn/lumina/plugins/TinyAsr.kt) | 保存语言选择，声明播放器字幕开关，请求打开转写页 | plugin-api |
| [离线字幕翻译](plugins/translation/) | 声明翻译许可、模型管理入口、显示模式和目标语言 | plugin-api |
| [translation](translation/) | 校验模型、调度字幕和调用本地翻译进程 | 无 |
| [speech](speech/src/main/java/cn/lumina/speech/) | 内部转写页、模型管理、音轨解码、离线识别、播放分段识别和字幕导出 | 无 |
| [plugins](plugins/src/main/kotlin/cn/lumina/plugins/Catalog.kt) | 汇总随包发布的插件 | plugin-api、具体插件 |
| [app 的插件适配层](app/src/main/java/cn/lumina/player/plugins/) | 页面渲染、持久化、校验、确认、跳转到原有功能 | plugin-host、plugins、speech、translation |

插件只依赖纯 Kotlin 接口。它拿到一次性的输入快照，并返回一组页面元素。宿主绘制页面并处理用户动作。页面关闭、切换插件或选项改变后，原页面元素即失效。宿主每次执行前再次检查启用状态、页面归属和声明的能力。

插件与主应用同进程，仅接纳随源码审查的内置实现。模块依赖和调用检查用于隔离业务逻辑，无法提供恶意代码沙箱。避免在模块初始化器和页面函数中执行 I/O、长时计算或启动线程。不要把视频、照片、身份特征、授权令牌或地址存进插件设置。

## 开放能力

| 声明 | 输入或操作 | 约束 |
| --- | --- | --- |
| `STATUS` | `inputs.status` 返回已保存的风格名、总强度、美颜开关、共享状态和本地缓冲秒数 | 未声明时为空。没有当前片源、角色或视频帧 |
| `BEAUTY` | `inputs.styles`、`Command.Recipe(style, amount, values)` | 内置风格名、0～100 总强度和可选单项调整。由用户确认保存 |
| `PLAYER` | `Command.Open(Capability.PLAYER)` | 打开播放器首页 |
| `LOCAL` | `Command.Open(Capability.LOCAL)` | 系统选片，由映柔接收 URI，插件看不到选择结果 |
| `STREAM` | `Command.Stream()` 或 `Command.Stream(url)` | 由用户输入或确认 HTTPS 直链，禁止带用户信息的地址 |
| `ROLES` | `Command.Open(Capability.ROLES)` | 打开原有角色库，由用户选择或移除角色 |
| `OVERLAY` | `Command.Open(Capability.OVERLAY)` | 打开原有模式选择与系统授权页面，不能静默开始共享 |
| `BUFFER`、`CAPTURE`、`DEBUG` | `Command.Open(对应能力)` | 打开原有播放缓冲、截图与延迟、调试显示页面 |
| `TRANSLATE` | `Command.Open(Capability.TRANSLATE)` | 由宿主管理离线翻译模型，并按设置处理内置播放器字幕。插件不能读取字幕或模型文件 |
| `PLAYER_CAPTIONS` | `Item.PlayerCaptions` | 仅声明字幕开关、语言和选项键。播放器及原始 URI 留在 Android 适配层与识别模块中 |
| `TRANSCRIBE` | `Command.Transcribe(Command.Language.CHINESE)` | 仅打开指定语言的转写页，用户自行选择模型、媒体和导出位置 |

转写命令接受 `CHINESE`、`ENGLISH`、`JAPANESE`。禁止使用 `Command.Open` 跳过语言选择。插件只传递语言，无法取得音轨、文件路径、模型或转写文本。[TinyASR 插件](plugins/tinyasr/)仅依赖接口。宿主在 `PluginAdapter` 完成跳转，`:speech` 在转写页独立使用 Media3 预览文件，按同一份字幕时间轴播放和导出。它不依赖主播放器、插件或美颜模块。[预览验证记录](DEVELOPMENT.md#0310-日语识别与字幕预览) · [转写验证记录](DEVELOPMENT.md#0290-tinyasr-语音转写)

美颜单项使用 [Knob](app/src/main/java/cn/lumina/player/Look.kt) 的枚举名和整数百分比。例如 `mapOf("SMOOTH" to 38, "LIGHT" to 22)`。每项按自身最小值、最大值校验，保留基础风格曲线和妆容款式。未启用的妆容款式不能直接设置非零强度。未知枚举、超范围或未知风格都会拒绝整套配方。带单项修改的配方保存为「自定」。保存会覆盖播放器已有的单套设置，取消不会写入。正在运行的悬浮窗保持原状态。

## 播放器字幕扩展

[TinyASR](plugins/tinyasr/src/main/kotlin/cn/lumina/plugins/TinyAsr.kt) 1.1 同时声明 `PLAYER_CAPTIONS` 和 `TRANSCRIBE`。插件版本及权限集参与启用记录的校验，旧版授权不会自动开启新能力。插件传入一项 `Item.PlayerCaptions` 和对应的语言 `Item.Choice`。宿主核对授权、控件归属、语言顺序和 0 或 1 的选项值。该能力不能通过 `Command.Open` 调用。

- [PluginApplication](app/src/main/java/cn/lumina/player/plugins/PluginApplication.kt) 监听主页面的前后台与布局变化。现有主页面没有会话接口，适配层按类型反射只读访问本应用唯一的 ExoPlayer 字段，定位顶栏和底栏。绑定失败会跳过挂载。播放器和美颜模块不导入插件，不进行字节码注入。
- [CaptionContribution](app/src/main/java/cn/lumina/player/plugins/CaptionContribution.kt) 只添加和移除插件自己的 CC 按钮、字幕层。它读取当前媒体、已选音轨在音频组中的序号及播放时钟，不控制进度、播放、倍速或音量。控制栏重建后挂回按钮，旧播放器、旧页面、停用和切后台均清理会话。
- [PlaybackCaptions](speech/src/main/java/cn/lumina/speech/PlaybackCaptions.kt) 管理单个片源的音轨窗口、识别任务和字幕缓存。插件实现拿不到播放器对象、片源地址、音轨或已识别文字。语言、开关通过插件运行时保存，网络授权只对当前会话有效。

音频组数量与系统解码器枚举的音轨数相同时，播放器字幕按音频序号选择音轨。尚未选定或数量不一致时，先尝试容器默认音轨，再回退到第一条。播放中选轨更新时丢弃原轨缓存和迟到的回调。独立转写页仍读取第一条音轨。识别提示仅在界面显示，不传给翻译插件。

## 字幕翻译扩展

[离线字幕翻译](plugins/translation/src/main/kotlin/cn/lumina/plugins/SubtitleTranslation.kt) 与 TinyASR 分开授权。原有插件无需新增权限。翻译设置使用 `mode`（仅原文、双语、仅译文）和 `target`（与 `Command.Language` 同序）。缺省为双语与简体中文。宿主只在唯一且已授权的 `TRANSLATE` 提供者存在时读取其选项。

[CaptionTranslation](app/src/main/java/cn/lumina/player/plugins/CaptionTranslation.kt) 使用独立的页面会话，调整译文时不改变识别任务、音轨或网络授权。语音模块仅提供当前和后续短句。引擎使用独立进程，只通过标准输入输出传递当次字幕文本。切换语言、停用字幕或退出播放会关闭翻译进程并释放会话缓存。模型需要用户主动安装。播放器、渲染器、悬浮窗和转写导出均不依赖翻译库。

## 添加一个插件

1. 在 `settings.gradle` 的模块列表加入 `:plugins:mytool`，新建 `plugins/mytool/build.gradle`，沿用以下两行。

```groovy
apply from: rootProject.file('plugin-module.gradle')
dependencies { implementation project(':plugin-api') }
```

2. 创建 `plugins/mytool/src/main/kotlin/cn/lumina/plugins/MyTool.kt`。以下示例用插件自己的滑杆调整「原生」总强度。用户点按钮后才会请求宿主保存。

```kotlin
package cn.lumina.plugins

import cn.lumina.plugin.*

fun myTool() = Plugin(
    id = "mytool.native",
    title = "原生强度",
    description = "选择下次播放的原生强度。",
    version = "1.0",
    capabilities = setOf(Capability.BEAUTY)
) { inputs ->
    val amount = (inputs.options["amount"] ?: 75).coerceIn(0, 100)
    if ("原生" !in inputs.styles) listOf(Item.Note("当前版本没有原生风格"))
    else listOf(
        Item.Slider("总强度", "amount", amount),
        Item.Button("查看并应用", "", Command.Recipe("原生", amount), primary = true)
    )
}
```

3. 在 `plugins/build.gradle` 的依赖中加入 `implementation project(':plugins:mytool')`，在 `Catalog.kt` 的 `builtIns()` 列表加入 `myTool()`。现有能力足够时，无需修改应用层或其他插件。
4. 为新模块添加单元测试，并执行 `./gradlew testDebugUnitTest :app:assembleDebug`。安装主 APK，确认默认未启用、取消操作不写入、停用后无法调用、重置只影响当前插件。

## 页面与状态

- `Item.Heading` 和 `Item.Note` 展示说明或计算结果。`Item.Slider` 持久化整数，`Item.Choice` 持久化从零开始的选项索引。`Item.Button` 绑定一条类型明确的宿主指令。每页最多 64 项，每个选择器最多 20 项。滑杆上下限都在 −10000～10000 内。
- 插件标识以小写英文字母开头，允许小写字母、数字、下划线、点和连字符，长度 2～64。选项键以小写字母开头，允许小写字母、数字和下划线，最多 40 位，同一页面不可重复。设置按插件标识隔离。
- 插件默认停用。启用记录包含接口版本、插件版本和能力集合。版本或能力变化后需重新启用。标识冲突和不兼容版本会显示原因并阻止启用。停用保留选项，重置清除该插件的选项。
- 新增宿主能力时，在 `plugin-api` 扩充声明和类型，在适配层补充展示、校验、确认和执行逻辑，补上回归测试。破坏兼容性的变更需递增 `API_VERSION`，同步审核插件。现有功能无需持有插件对象或订阅插件事件。
