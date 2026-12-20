# 映柔开发指南

[项目首页](README.md) · [构建与签名](BUILD.md) · [冻龄参数](FROZEN.md) · [原生参数与手势](NATIVE.md) · [小脸与遮挡测试](SMALL_FACES.md) · [时序与缩放测试](STABILITY.md)

本指南对应 SuYan 仓库中的映柔 0.4.1。应用在播放自己的视频时处理画面。声音与播放进度由 Media3 管理，原视频不会被重编码。当前没有录制、导出或对其他应用加滤镜的功能。

## 0.4.1 变更与验证

- 新增[冻龄风格](FROZEN.md)。按录屏的 27 项读数设置，在脸型、眼鼻、唇颊分组中显示对应选项。风格栏与桌面回放命令只保留高级、原生、冻龄、精致。
- 偏好版本升至 4。`Look.restore` 优先读取仍在列表中的预设。旧版「自然」「清透」「暖颜」已保存版本号和前八个滑杆时恢复为「自定」，记录不全则回到「高级」。旧自定项的 `nativeCurve` 迁移到 `finish`。总强度和开关仍独立存取。
- 通过 30 项 JVM 测试、发布构建、签名校验、16 KB 对齐检查、Mesa 着色器编译和 18 组分屏与缩放测试。用同一张已定位人脸和同一组网格对比前后两版着色器，高级、原生和精致的输出逐像素相同。单独关闭冻龄的口红、腮红、眼妆、立体均产生了可见像素变化。将全部滑杆归零，测试帧与输入逐像素相同。
- 用冻龄离线回放两段 30 帧／秒 SDR 样片。特写序列共 233 帧（含补齐的重复帧），均直接检出。侧脸与运动序列共 345 帧，343 帧直接检出，另外 2 帧由跟踪延续。轨迹连续不能证明局部形变准确或真机播放无闪烁。
- 在 Android 9 x86 软件模拟器中先安装 0.4.0 并选择「清透」，再用同一签名的 0.4.1 覆盖安装。打开同一段测试视频，四个风格按钮均未选中，磨皮保留为 40。切换至冻龄后，核对了磨皮 90、西柚色 50 和减龄立体 60。
- 再次冷启动模拟器时，Android 系统界面短暂无响应，截屏曾出现花屏，模拟器日志有帧缓冲区错误。等待系统恢复后，播放器正常显示冻龄效果，将嘴巴宽度从 −20 调至 −33，强制停止应用后重新打开，确认数值仍为 −33，面板保留西柚色和日常腮红。模拟器使用静帧短片，无法据此估算真机的处理帧率和功耗。

## 0.4.0 变更与验证

- 新增「原生」预设和 22 个调节项。总强度默认 100，保留旧版自定义参数。参数来源、默认关闭项和效果限制见[原生风格说明](NATIVE.md)。
- 对比移到显示阶段。两侧使用同一帧，白线可拖动，快速松手时以最后一次触摸位置为准。支持最高 6 倍双指缩放、单指平移和左侧一键还原。
- 发布构建及 26 项单元测试通过。Mesa 检查了 18 组裁剪与分屏状态。两段素材离线回放共 578 帧，其中 2 帧依靠跟踪延续定位。Android 9 模拟器验证了覆盖安装和手势，尚未测量实体手机的实时帧率与功耗。

## 换环境发布

[构建指南第 4 节](BUILD.md#4-构建和签名正式版)记录了原签名配置和[换环境恢复步骤](BUILD.md#换环境恢复签名)。仓库中只有 GnuPG 加密归档，独立随机生成的 256 位恢复码由密钥持有人在仓库外保管。只在可信环境解密。不要在公开工作流、构建日志、源码或附件中传递恢复码或解密结果。若恢复码泄露，旧提交中的归档也有风险，单独替换当前备份无法撤回旧副本。

在 Linux、JDK 17 和 Android Build Tools 35.0.0 下，用 0.4.1 的干净源码离线构建，分别验证了交互输入和口令文件两条签名路径。预期指纹不匹配会在签名前退出。

本次另用 GnuPG 2.4.7 测试了迁移。错误恢复码无法解密。在临时主目录中执行恢复命令后，密钥库和签名口令文件均与原件逐字节相同，权限为 `600`，重复恢复不会覆盖已有目录。用恢复后的文件给未签名 APK 签名，v2、v3 和对齐检查均通过，证书指纹与 0.4.0、0.4.1 一致。未改变应用代码或版本，未在另一个账号上执行签名。

## 每次开发完成后

按[项目交付约定](AGENTS.md)同步更新本指南，记录实际执行的测试和未验证的范围。检查待提交差异后，将代码、测试和配套文档一起推送到 GitHub，核对远端分支并保留提交链接。

## 从一次播放读懂代码

Kotlin 入口位于 [cn.lumina.player](app/src/main/java/cn/lumina/player)，渲染程序位于 [assets/glsl](app/src/main/assets/glsl)。

| 步骤 | 阅读入口 | 数据与职责 |
| --- | --- | --- |
| 选择片源 | [MainActivity.kt](app/src/main/java/cn/lumina/player/MainActivity.kt) 的 `open` | 校验本地内容 URI 或 HTTP(S) 视频直链，建立 ExoPlayer。显示表面就绪后开始准备播放 |
| 接收画面 | [Film.kt](app/src/main/java/cn/lumina/player/Film.kt) 的 `onSurfaceCreated`、`render` | 从 SurfaceTexture 接收外部纹理，应用解码变换，保存当前帧和前一帧。美颜处理长边上限为 1920 像素 |
| 分析人脸 | [Portrait.kt](app/src/main/java/cn/lumina/player/Portrait.kt)、[FaceSearch.kt](app/src/main/java/cn/lumina/player/FaceSearch.kt) | 分析图长边最多 480 像素。单线程执行 MediaPipe，返回最多两张脸、边界和定位参考图 |
| 匹配帧与人脸 | [FrameTimeline.kt](app/src/main/java/cn/lumina/player/FrameTimeline.kt)、[Tracking.kt](app/src/main/java/cn/lumina/player/Tracking.kt)、[Registration.kt](app/src/main/java/cn/lumina/player/Registration.kt) | 按播放段和时间选择检测结果，对轮廓与姿态做滤波，依据画面变化修正检测间隙的位置 |
| 生成美颜图像 | `Portrait.kt` 内的 `FaceMesh`、[Graphics.kt](app/src/main/java/cn/lumina/player/Graphics.kt)、`Film.paint` | 生成脸部、五官保护和嘴唇蒙版，上传姿态参数，执行引导滤波及局部形变 |
| 输出与补帧 | `Film.display`、[Motion.kt](app/src/main/java/cn/lumina/player/Motion.kt) | 按视频宽高比显示。实验性补帧默认关闭，开启时通过 LiteRT 估算运动，用相邻两张已处理的纹理合成中间帧 |

遇到选中的 PQ 或 HLG 视频轨，播放器改用原画。GL 初始化或解码失败时查看 `MainActivity.fallback`。不要把兼容播放下缺少美颜误判为人脸检测失败。

## 修改时要保持的约定

### 帧时序与线程

- GL 线程独占纹理和帧缓冲。人脸检测器空闲时才借出分析缓冲区，后台线程使用完毕后释放占用。检测忙时不积压旧帧，GL 线程仍可为当前帧生成灰度参考图。
- 播放中通常延迟一帧显示，暂停时排空延迟。不能因检测刚完成就把显示切换到未来帧。不要把解码器时间戳与系统绝对时间直接相减。
- 拖动和循环换段时调用 `Film.flush()`。旧播放段的模型结果不能用于新画面。调整滑杆和重绘暂停帧不应重复推进跟踪器。
- MediaPipe 的视频时钟单调递增。选择要显示的检测结果时使用画面自己的时间和播放段编号。两种时钟用途不同。

### 小脸、歪头和短暂遮挡

全景用 VIDEO 模式。需要查找小脸时，独立的 IMAGE 模式实例检查局部区域。搜索从中心向外展开，找到人脸后锁定区域，约每 450 毫秒复查全景。局部失败时可在上次确认的鼻尖附近重试，按距离和尺寸变化排除不合理的结果。局部模型不可用时保留全景检测。

`Tile.project` 将裁剪区内坐标映射回整帧归一化坐标，原点在左上角。计算横纵距离前分别乘画面宽和高。局部裁剪只影响检测输入。画面构图、黑边判断、参考图和渲染坐标始终以整帧为准。

短暂漏检时，跟踪器尝试将上次有效位置配准到当前画面。自上次确认起超过 120 毫秒后逐步减弱，到 285 毫秒停止沿用旧位置。画面差异过大时可提前退出。重新找到人脸时逐步恢复。角度增益会限制瘦脸、瘦鼻和扩展几何调整。判断问题时要分别检查是否有轨迹、轨迹强度、脸型系数与局部肤色蒙版。

### 预设和着色器

1. 预设和参数定义在 [Look.kt](app/src/main/java/cn/lumina/player/Look.kt)。`Knob` 的顺序对应本机偏好键，前八项沿用旧版顺序。后 22 项按顺序装入六组 `vec4`，最后一组的前两个分量为眼妆和立体强度，后两个分量分别标记原生和冻龄，互斥。调节单项或总强度时保留 `Finish` 枚举值。调整总强度时只缩放渲染副本，分项配方和负值保留。新增项要同步检查 `sections`、取值范围、偏好存储、桌面工具与着色器。原始配方见[原生](NATIVE.md)和[冻龄](FROZEN.md)参数表。
2. 改磨皮范围检查 `Film.paint`、`DOWN_FRAG`、`BOX_FRAG`、`AB_FRAG` 和 `NEIGHBOURS`。改脸型或眼睛先核对 `FaceMesh.pose`、`eyes` 与 [FINAL_FRAG.frag](app/src/main/assets/glsl/FINAL_FRAG.frag) 中的像素单位及数组布局。
3. 增减 uniform 或渲染步骤时同步修改 [tools/replay.py](tools/replay.py) 的 `paint`，避免桌面预览与安卓代码走不同路径。

### 显示与触摸

[VideoWindow.kt](app/src/main/java/cn/lumina/player/VideoWindow.kt) 以整幅视频为基准保存缩放比和中心，分割线另存为可见宽度中的比例。屏幕坐标原点位于左上，`Film.display` 转换到 GL 视口时才反转纵坐标。`PRESENT` 和 `MID` 共享相同的取样区域。面板边距、系统栏与横竖屏变化后重新计算可见区域。

[VideoGestures.kt](app/src/main/java/cn/lumina/player/VideoGestures.kt) 在触摸开始时按距分割线 24 dp 判断命中。移动超过系统阈值后，在分屏拖动和画面平移中选择一项。第二指落下会终止单指操作，重新记录双指中点与距离。抬起一指后使用剩余手指的实际位置，避免跳动。左侧还原按钮与视频共用布局，播放栏隐藏时仍可用。

原画纹理来自跟处理帧相同的 `input`。拖动时只改变最后一次采样，暂停画面已有配对且人脸结果未更新时跳过整套美颜。分屏和按住看原片时暂缓补帧，防止两个时刻的内容拼在同一屏。切换片源时恢复 1 倍及居中分割。

## 测试与定位

先按 [BUILD.md](BUILD.md) 准备 JDK 和 Android SDK。在仓库根目录执行以下命令。

```sh
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests 'cn.lumina.player.FaceSearchTest'
```

[测试目录](app/src/test/java/cn/lumina/player) 中，`FaceSearchTest` 覆盖局部图像提取、坐标还原、重新搜索和恢复强度，`FaceMeshTest` 检查网格输入与边界，`StabilityTest` 检查时序、双人、漏检、缩放与切镜。`LookTest` 检查预设数值、兼容性和强度。`VideoWindowTest` 检查视口、缩放中心、平移边界和分割线。

### 桌面回放

可选环境为 Linux、Mesa EGL/GLES 3、JDK 17、Python 3.12。准备自己有权使用的短 SDR 恒定帧率视频，长边不超过 1920 像素。以下示例把输入放在 `test-media/sample.mp4`。两次运行的输出目录须事先不存在。

```sh
./gradlew compileDebugKotlin
python3 -m venv .venv
. .venv/bin/activate
python -m pip install mediapipe==0.10.32 opencv-contrib-python PyOpenGL numpy
python tools/verify_shaders.py
python tools/check_display.py
python tools/replay.py test-media/sample.mp4 frames --preset 冻龄
python tools/replay.py test-media/sample.mp4 sparse --preset 高级 --sample-ms 66 --track-only
```

[MeshStream.java](tools/MeshStream.java) 使用 Gradle 编译出的 Kotlin 类决定检测区域和跟踪结果，Python 运行模型并调用应用的着色器。首条回放生成 PNG 和 CSV，第二条只记日志。若更新 Kotlin 版本，检查脚本中的标准库缓存路径。这里的计算耗时不能用作真机帧率。

| `tracking.csv` 列 | 排查方法 |
| --- | --- |
| `time_ms`、`detection_ms` | 两者相差过大时，检查检测周期与配准效果 |
| `detected`、`passes` | `-1` 表示这帧没有运行检测，`0` 表示运行后未找到脸。模型调用次数可用于估算重试开销 |
| `faces`、`strength` | 检查渲染端是否仍有可用轨迹。即使当帧漏检，短时间内仍可能有轨迹 |
| `center_x`、`center_y`、`width_px`、`shape` | 对照原视频运动，检查第一张脸的眼线中点、脸宽和实际瘦脸系数是否突变 |

### 真机检查

- 从旧版分别保存已移除的预设和自定值后覆盖升级，检查恢复结果。确认风格栏只有四项。点「冻龄」核对磨皮 90、自然瘦脸 40、嘴巴宽度 −20、西柚色 50 和减龄立体 60。修改一个滑杆并重启，确认自定状态下仍显示冻龄妆容名称。
- 选中「原生」核对 100、额头 −25、嘴巴宽度 −5、豆沙粉 50。修改并重启，核对负值。总强度调至 0 验证原画，再点「原生」恢复默认值。
- 逐项检查暂停和播放两种状态。拖动分割线到两侧边缘，双指放大，松开一指后继续平移，再点还原。确认原片和处理画面没有错帧、分割线不随平移移动、还原不改变播放位置。打开或关闭美颜面板后重复上述动作。

- 用同一段片源先关补帧、开高级，依次检查正脸、歪头、低头、短暂遮挡、完全离开、重新入画。测试黑边和快速推拉时检查轮廓是否漂移。
- 测试暂停、长按原画、分屏、反向拖动、循环、旋转和切换片源。确认切镜后没有沿用上一张脸。
- 单独打开补帧，观察重影、发热、音画同步和回退。记录机型、系统、片源尺寸、帧率、预设及问题时间点。提交报告前清除视频地址中的令牌等隐私信息。

## 模型和数据管理

[SHA256SUMS](SHA256SUMS) 记录仓库内模型、图模板和 Wrapper JAR 的校验值。[flow_graph.py](tools/flow_graph.py) 仅供维护补帧图时使用，会重写 `graph.tpl` 和 `slots.json`。需要 `tflite`、`flatbuffers`、`numpy` 和 `ai-edge-litert`。重建时应一起复核两个输出、合成运动测试与校验值。

保留 [第三方许可](app/src/main/assets/licenses) 和 Framegen 的原始权重及声明。仓库没有附带发布密钥。测试视频、截图、关键点、跟踪日志和签名文件都应留在本机。提交前运行 `git diff --cached --stat`，逐项确认新增的文件。
