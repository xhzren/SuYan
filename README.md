# SuYan

**映柔 · Lumina 0.6.0**　Android 视频美颜播放器

[童真、经典与新版高级](STYLES.md) · [幼态参数](YOUTH.md) · [冻龄参数](FROZEN.md) · [原生参数和手势](NATIVE.md) · [构建与安装](BUILD.md) · [开发指南](DEVELOPMENT.md) · [小脸跟踪测试](SMALL_FACES.md) · [画面稳定性测试](STABILITY.md)

个人自用的安卓视频播放器。支持打开本地视频或 HTTP / HTTPS 视频直链，在播放时自动处理人脸。所有美颜运算在手机上运行，关闭后可直接查看原画。原文件不会被覆盖。本版没有导出、录制和全局悬浮功能。

> 仓库随附的 [Framegen 模型权重](app/src/main/assets/licenses/Framegen-weights.txt) 仅限个人使用和非商业研究。再分发需保持原样并保留许可声明。其他组件的许可见[许可及来源](#许可及来源)。

## 开始使用

1. 将签名 APK 下载到 Android 8.0 或更高版本的手机上，点击文件安装。需要 OpenGL ES 3.0。系统若提示授权，请仅给打开 APK 的来源临时安装权限。
2. 进入「打开本地视频」，选择一段明亮、正脸、清晰的普通 SDR 视频。也可从系统的分享菜单把视频发送给映柔。建议先用 H.264 编码的 MP4。
3. 点「播放网络视频」可粘贴 MP4、HLS（.m3u8）或 DASH（.mpd）直链。优先用 HTTPS。网页分享链接、需登录或有 DRM 保护的内容无法直接使用。格式和最高分辨率取决于手机解码器。
4. 轻触画面显示控制栏，双击暂停或播放。按住画面临时查看原片，松开恢复。右上角的分屏图标可以对比左右画面，左边是原画，右边是处理结果。左右拖动白线或箭头可动态比较。分屏期间暂缓补帧，保证两边时间一致。
5. 点「美颜 → 风格」选择[高级、童真、经典](STYLES.md)、[原生](NATIVE.md)、[冻龄](FROZEN.md)、[幼态](YOUTH.md)或精致。左右滑动浏览卡片，用上方滑杆调节总强度。底栏可直接点选眼妆、口红、腮红和立体。左右滑动底栏可进入肤质、脸型、眼鼻和唇颊。右上角的状态按钮可快速停用整套美颜。
6. 双指张开可放大至 6 倍，单指在分割线以外平移。捏合缩小或点左侧中部的半透明「还原」返回原始大小。
7. 播放控制栏支持进度拖动、倍速、单片循环和横竖屏切换。上次打开且获得持续读取权限的本地文件会保留一条继续播放记录，点记录旁的 × 可删除。网络地址不会加入播放记录。

## 单独换妆

先在「美颜 → 风格」选一套配方，然后在底栏点选妆容模块，点缩略图换款，拖动上方滑杆调节强度（0–100）。例如选「童真」后再加冰透眼妆、元气橘、冻伤腮红和水光立体，肤色和脸型会保留。屏幕较窄时，分类栏和缩略图栏都可左右滑动。

| 模块 | 选项与首次单选读数 |
| --- | --- |
| 眼妆 | 无、经典 45、冰透 30、美拉德 100、韩漫 60 |
| 口红 | 无、珊瑚色、西柚色、豆沙粉、元气橘、复古红。五款均为 100 |
| 腮红 | 无、日常、甜橙、蔷薇、知性、冻伤。五款均为 100 |
| 立体 | 无、自然 0、英俊 40、水光 40、V脸 40、减龄 40 |

- 选「无」仅关闭当前模块。选中某一款后调至 0 仍保留选中状态。**单独初选「自然」立体时，向右拖动才会出现效果。** 每款独立记住上次读数，重启后保留。初始读数取自[配置录屏](DEVELOPMENT.md#060-变更与验证)。
- 修改单项后显示「自定」。重新选择整套风格会恢复这套配方和总强度 100。回转箭头恢复整套「高级」。例如「高级」仍使用复古红 20、知性腮红 70、美拉德眼妆 45 和 V脸立体 40。
- 「唇颊」可直达口红和腮红，「眼鼻」可直达眼妆和立体。旧版「唇色」和「红润」仍是独立参数，关闭口红或腮红不会清除它们。

## 人像处理

打开视频后，右上角显示「✦ 高级」时才表示已检测到人脸并使用该预设。「美颜已开」只表示开关已打开。想复查特写，可双击暂停，点美颜选择「高级」，点完成，再用右上角的分屏按钮查看左右差别。

- 针对横屏远景和录屏内的小脸，先查整帧，必要时从中心向周围分区搜索。定位后主要检测已锁定的区域，约每 450 毫秒重新检查全景。短时漏检时，在上次鼻尖附近再试一次，并排除尺寸和位置变化过大的对象。局部坐标投回整帧，画面构图保持原样。新模型实例只在需要局部检测时启动，若初始化失败则继续使用全景检测。
- 在接近瑕疵尺寸的环形区域采样，将局部肤色和大范围引导滤波结果结合，减弱小面积暗斑与泛红，同时保护眼眉、唇缘和鼻孔。
- 以双眼连线为基准调整下半脸、鼻翼与眼睛，根据侧脸角度降低变形幅度。瘦脸滑杆也控制下半脸长度。检测成对黑边并限制边缘位移。
- 播放时固定缓存一帧，暂停时显示最后一帧。30 帧视频通常会多出约 33 毫秒的视频延迟。检测速度变化不再切换前后两帧，原画、分屏和美颜共用相同的画面时序。拖动和循环后清空跟踪状态，等待新画面时保留已显示的画面。首帧会短暂等待模型准备与定位。
- 检测结果与输入帧一起记录。用缩小的亮度图估算平移、缩放、旋转，将最近的有效人脸定位到待显示帧。快速推近时，裁出画面的轮廓参考双眼间距修正。对小幅噪声、异常检测点和黑边变化做时间滤波。
- 暂时漏检时，根据画面匹配结果延续跟踪，超过 120 毫秒后逐步减弱，285 毫秒后停止使用旧位置。画面内容明显不匹配时可提前停止。轨迹已经完全消失时，在同一播放段重新找到脸会渐进恢复效果。长时间遮挡、频繁切镜和检测持续超时仍可能影响效果。
- 此版本按普通 SDR 人像视频调试。预设名称只表示本应用的一组参数。它未使用抖音的模型、滤镜或专有 SDK。强烈磨皮可能损失皮肤纹理。两侧裁切严重时，脸型调整会受到边缘保护的限制。

## 实验性 AI 补帧

在播放页点「补帧」并选择「本次开启」。默认关闭，仅在当前视频内生效。更适合 12 至 30 帧、原速播放、连续运动的片段。模型加载完成前维持原帧率。静止画面、画面差异过大、时间间隔不合适或设备处理过慢时可能跳过补帧。出现重影、发热或声音不同步时建议关闭。没有锁定 60 帧的保证。

本版在 Android 上实现了 Framegen v7s 运动估计主网络的 LiteRT 推理。原始文件不变，运行时转换卷积布局，在固定中间时刻估算低分辨率运动场和混合权重，由 GLES 采样两张已处理的画面。未运行原版 WebGPU 管线中的遮挡修复头。本版没有引入超分模型。

**用途限制**　随包提供的 Framegen 模型权重仅供个人使用和非商业研究。按许可可随声明原样再分发，不得出售或随收费产品、服务打包。具体见 app/src/main/assets/licenses/Framegen-weights.txt。开源代码和模型的许可各自适用。

## 运行边界

- 当前同时处理最多两张脸。快速运动、遮挡、远距离人物和严重压缩会影响跟踪。美颜路径的最长边上限为 1920 像素，原画对比也受这个处理分辨率限制。
- 没有可用的人脸轨迹时显示原画。检测到 HDR 或美颜渲染初始化异常时，尝试系统原画兼容播放。已对同一素材做离线画面对照，录屏尺寸与压缩不同，尚无同设备实时对测结果。
- 应用不申请摄像头、麦克风或整个媒体库权限。通过系统文件选择器读取授权的视频。播放网络媒体会访问相应服务器，HTTP 明文链接会有传输风险。人脸坐标仅在内存使用，不上传视频帧。第三方组件可包含标准运行指标收集功能。
- 本版本为个人试用构建。真机帧率、续航、不同厂商解码器、直播与不同网络环境均需进一步测试。

## 工程说明

使用 JDK 17、Android SDK Platform 35、Gradle 8.10.2、Android Gradle Plugin 8.7.3 和 Kotlin 2.0.21。在 Android Studio 打开本目录或在配置好 Android SDK 的环境运行以下命令。首次构建需要联网下载公开依赖。使用其他签名证书的 APK 无法覆盖安装原版。维护者换环境时可按[构建指南](BUILD.md#换环境恢复签名)使用单独保管的恢复码解开签名备份。

```sh
./gradlew testDebugUnitTest assembleDebug
```

调试版位于 app/build/outputs/apk/debug/app-debug.apk。正式构建可以使用 Android Studio 的签名向导和自有密钥。工程使用原生 Android Views、Media3 ExoPlayer、MediaCodec、SurfaceTexture、OpenGL ES 3.0、MediaPipe Tasks Vision 和 LiteRT。无需商业 SDK 的密钥。

| 源文件 | 功能 |
| --- | --- |
| MainActivity.kt、Design.kt | 播放控制、本地选择器、网络输入和界面基础组件 |
| BeautyPanel.kt、PreviewTile.kt | 美颜面板、风格卡片、妆容图标与强度滑杆 |
| Film.kt、Graphics.kt | 解码表面、纹理、缩小取样、脸部蒙版、引导滤波、合成与显示 |
| Look.kt、Makeup.kt | 风格、单项范围、妆容选择与记忆、总强度和扩展参数的传递顺序 |
| VideoWindow.kt、VideoGestures.kt | 画面裁剪、手势焦点、分屏命中与缩放还原 |
| Portrait.kt、FaceSearch.kt | 异步 478 点检测、局部搜索、坐标还原、黑边识别、五官保护与形变参数 |
| Tracking.kt、FrameTimeline.kt、Registration.kt | 轨迹筛选与渐变、帧时序和画面配准 |
| Motion.kt | 个人许可的运动估计和中间帧 |
| app/src/main/assets/glsl | GLSL ES 3.00 着色器 |
| tools/flow_graph.py | 构建并验证无学习参数的推理图模板。已有模板随包分发，安卓编译无需执行 |
| tools/verify_shaders.py | Linux Mesa EGL 着色器编译与链接测试 |
| tools/check_youth.py | 用合成数据检查眼妆、口红、腮红和立体效果 |
| tools/replay.py、tools/MeshStream.java | 离线回放，复用 Gradle 编译的 FaceMesh、应用模型和着色器 |

## 桌面回放测试

可选的测试环境为 Linux、Mesa EGL、JDK 17 和 Python 3.12。在工程根目录执行以下命令。需要可读的 Gradle 依赖缓存，输出目录须为新目录。建议用短小的恒定帧率 SDR 样片，长边不超过 1920 像素。

```sh
./gradlew compileDebugKotlin
python -m pip install mediapipe==0.10.32 opencv-contrib-python PyOpenGL numpy
python tools/verify_shaders.py
python tools/check_display.py
python tools/check_youth.py
python tools/replay.py sample.mp4 frames --preset 经典
python tools/replay.py sample.mp4 sparse --preset 高级 --sample-ms 66 --track-only
python tools/replay.py sample.mp4 mix --preset 童真 --eye ice --strength 73 --lip orange --lip-strength 63 --blush frost --blush-strength 35 --contour glow --contour-strength 40
```

第三条回放命令在童真上组合四种妆容。省略某个模块时沿用预设，指定类型并省略对应强度时使用该款初始值。`none` 关闭该模块。用 `python tools/replay.py --help` 查看所有选项。

Kotlin 决定每一帧的搜索范围，Python 运行相同的检测模型，Kotlin 完成跟踪，Mesa 运行应用滤镜。工具输出无声 PNG 序列和 tracking.csv。日志列出画面时间、检测时间、人脸数、第一张脸的眼线中点、脸宽和跟踪强度。最后三列为本轮直接检出的脸数（未运行时为 -1）、模型调用次数和实际瘦脸系数。日志含面部位置，应按个人数据保存。第二条回放命令每隔至少 66 毫秒才执行一次检测，间隙中继续做画面配准，并只保存日志。可对比两次输出，检查检测频率降低时脸宽和眼线是否稳定。处理耗时不代表手机帧率。实际播放还受到硬件解码、颜色转换、异步调度和 GPU 精度的影响。源码包不含测试素材、用户画面、明文签名凭据或备份恢复码。

此前的小脸测试详见 [0.3.1 回放记录](SMALL_FACES.md)。[0.3.0 记录](STABILITY.md)中的稀疏回放采用旧方法，先对所有帧执行模型，再筛选送入跟踪器的结果。

## 许可及来源

应用内从右上角信息按钮进入「开源许可」。源码及模型附带的许可文本位于 app/src/main/assets/licenses。

- [AndroidX Media3](https://github.com/androidx/media)、[MediaPipe](https://github.com/google-ai-edge/mediapipe)、[Face Landmarker 模型](https://huggingface.co/litert-community/MediaPipe-FaceLandmarker)、[LiteRT](https://github.com/google-ai-edge/LiteRT) 采用 Apache-2.0。模型按原文件打包。
- [柔光](https://github.com/daoguang1012/rouguang-video-beauty/tree/d9bd8a547ae19dc920a916d407ddea3bfa065114) 的 MIT 许可美颜代码已适配 Android，调整了坐标、唇色通道、局部锐化和蒙版。五官局部变形参考 [Face Beautifier](https://github.com/ctbot000/face-beautifier/tree/ca5ad40b58e2d0133de6b22282b29000d3667046) 的 MIT 许可实现。
- [Framegen 1.4.0](https://www.npmjs.com/package/framegen/v/1.4.0) 的代码使用 MIT 许可，[模型另有使用条件](https://github.com/MONZikWasTaken/Framegen/blob/main/WEIGHTS_LICENSE.md)。包含未经修改的 rt_v7s.bin、rt_v7s.json 和许可说明。
