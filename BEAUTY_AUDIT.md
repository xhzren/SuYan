# 映柔与抖音的美颜单项技术核对

[开发路线](ROADMAP.md#单项对照路线) · [映柔 0.27.1 源码基线](https://github.com/xhzren/SuYan/tree/c8c0664f9b32a497c29efbc3c1e4c302500ee626) · [同图测量](#官网静态样图) · [逐项表](#逐项表) · [复现](#复现)

**结论**　映柔使用自己的 MediaPipe、Kotlin 和 GLES 处理链。字节公开的方案也用人脸关键点、二维形变、选区和颜色变换，但具体检测模型、妆容贴合方式、调节范围和部分颜色响应有可核实的差异。**30 项里，能证实与当前抖音客户端内部算法相同的有 0 项。** 这表示尚无一项通过实现级核验。不能据此推断每项算法都不同，也不能给出相似度百分比。

- **美白优先查色调与作用范围。** 同一张官网原图上，映柔满档的脸颊亮度接近自然暖白示例，蓝通道增量明显偏小。暖色背景也可能被提亮。加缓冲无法改变同帧颜色计算。
- **清晰和锐化要分开。** 映柔的清晰主要加强局部高频和眼部亮度。公开 SDK 将锐化和清晰分别控制。口红、腮红、白牙也有独立的素材和混合问题。
- **形变先对方向和范围。** 与火山 4.7.1 起的 Pro 参数表相比，有五个候选同名或同义项在映柔只能单向调。眼妆还需区分经典与另外三款的闭眼行为。

本次没有使用录屏或用户素材，没有运行抖音或商用 SDK。下文把字节公开说明、公开样图测量和映柔代码实测分开。没有改变应用、美颜默认值或正式包。

## 参照对象与证据

| 证据 | 能确认的事实 | 边界 |
| --- | --- | --- |
| [火山引擎 SDK 概述][overview]、[移动端更新日志][log] | SDK 用于抖音等产品。4.7.1 记载普通版对齐当时的**抖音直播**，Pro 部分素材对齐**抖音主拍**。Pro 磨皮、锐化、清晰明确保留自身效果 | 本地视频编辑、拍摄、直播、后续灰度版本可能有各自的实现和参数 |
| [4.7.3 更新日志][log] | 明确指向抖音 **30.4.0**，列出普通版瞳孔、眼睑下至、鼻梁、鼻翼、丰唇等，Pro 丰上唇、水光、减龄等 | 只对该版本所列项有效。普通丰唇与 Pro 丰上唇分别核对 |
| [人脸检测与分析][face]、[产品功能][features]、[更新日志][log] | 4.7.1 提到 240/280 点模型 V15、皮肤分割 V5.1 曾对齐抖音。文档描述 280 点美妆、每眼 22 点、每侧虹膜 20 点、嘴唇 64 点。4.8.0 记载大角度脸眼网格升级 | 点数无法直接衡量贴合质量，具备某模型也无法证明某滑杆每帧使用它 |
| [抖音官网下载页][dy] 和 [火山引擎 Android Demo][demo] | 从官网链接取得的样本分别为 com.ss.android.ugc.aweme.mobile 32.2.6 和 com.effectsar.labcv.demo 4.9.0。两包均通过 apksigner 签名校验，arm64 的 libeffect.so 分别为 27,406,248 与 35,754,952 字节 | 仅核对包信息、签名和资源目录。不同文件大小排除同一份二进制，同名库无法证明相同调用。下文素材文件名均来自 **Demo**，没有把官网样本当作用户安装版本 |
| [字节专利 CN108961189B](https://patents.google.com/patent/CN108961189B/zh) | 先求平均肤色、由矩阵和参数得到目标平均肤色、据此调图。映柔使用局部颜色场与逐通道曲线 | 可以比较技术思路，没有证据表明客户端正在执行此专利 |

包文件 SHA-256，用于复查官网资源变化。这里只记录公开包摘要，不附安装包、素材或模型。

- 抖音 32.2.6　`46a3ebd3cf4b9a5020ebcea3aee02facaa80a7baae492b2c12090e5e0999baf0`
- CV Demo 4.9.0　`4bf87591b6639c9ef42eea7723057cd1b693ad50aeb62491e1426c0c54061c17`

### 从资源目录看处理环节

以 [4.7.1 素材表][keys]、[妆容参数表][makeup] 和 [4.9.0 Multi 表][multi] 定位 Demo 中 ComposeMakeup 的目录。文件名提供查证线索，无法推出着色器公式、执行顺序、默认启用条件或模型权重。

| Demo 素材 | 可复查的资源名 | 映柔对应路径 |
| --- | --- | --- |
| beauty_ziran_standard | skinSeg、mask、blur1/2，filter_skin.png、filter_bg.png，另有 temperature_max/min | [暖色场](app/src/main/assets/glsl/WHITEN_FIELD.frag) 和 [逐通道提亮][frag]。没有独立冷暖参数 |
| whiten_clear_Android_lite | skinestimate、maskrefine、clear_filter、foundation_filter。素材表明确写 Lite 美白未开皮肤分割 | 有效人脸触发，同一像素的肤色特征和周边暖色决定增量 |
| beauty_Android_standard | GeneralEffect_HDSmooth 下有 jointblur、maskGen、contrast_enhance、sharpen 等 | [引导滤波系数](app/src/main/assets/glsl/AB_FRAG.frag)、分频与局部增强 |
| reshape_v8、reshape_v8_lite | single_person.frag、multi_person.frag | [人脸网格](app/src/main/java/cn/lumina/player/Portrait.kt) 定位，通过 [最终着色器][frag] 合成逆向采样坐标 |
| whiten_teeth_standard、whiten_teeth_Android_lite | teeth_lookup、teeth_mask、lips_keypoint 网格 | 口腔近似范围、亮度与色差门限 |
| lip/lite、blush/lite、eyeshadow、facial | 西柚色有唇关键点网格，日常与甜橙有 faceuv 网格及 blusher000，韩系眼影有 eye_part 网格，部分修容有 facialSeq | 唇区混色、解析形状和高光阴影。具体款式见下表 |

## 官网静态样图

从[火山产品页][features]的四张带原图的公开拼图取样。每张只把原图送入映柔，走 MediaPipe、Kotlin FaceMesh 和生产 GLSL。渲染端附加增强关闭，使用标准底色，单开对应款式 0、25、50、75、100。**官网效果图没有注明强度、版本、是否叠加其他处理。** 下表比较官网展示结果与映柔可调范围的正端点，只用于发现差异。均值受图片重采样、构图与区域选择影响，不能作为抖音误差、等强度结论或发布门槛。

### 美白

以画面左侧脸颊为例，数值是相对同一原图的区域均值变化。亮度按 0.299R + 0.587G + 0.114B 计算，通道为 8 位。官网三种颜色共用一张原图，映柔只有一条美白强度曲线。

| 输出 | 脸颊 ΔR | ΔG | ΔB | 脸颊 Δ亮度 | 上臂 Δ亮度 | 冷色背景 Δ亮度 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 官网自然暖白 | +5.7 | +16.6 | +21.0 | +13.9 | +10.3 | +1.2 |
| 官网白皙冷白 | +2.8 | +26.5 | +40.4 | +21.0 | +15.7 | +1.2 |
| 官网粉白 | +14.0 | +26.9 | +33.3 | +23.8 | +16.8 | +1.2 |
| 映柔 50 | +1.5 | +9.8 | +8.1 | +7.1 | +3.5 | 0 |
| 映柔 100 | +2.9 | +19.7 | +16.2 | +14.3 | +7.1 | 0 |

自然暖白的脸颊取样框上下、左右各偏移 4 像素，9 个位置的蓝通道增量范围为 +19.3 至 +22.6。映柔满档在原框为 +16.2。**仅靠线性放大强度，很难同时保住亮度、色调和手臂响应。** 该检验只评估小幅配准误差，不能排除官网图片中额外的润色。

合成图另测同色背景。固定一张有效正脸，满档将整张暖色 RGB (186,137,109) 变成 (203,165,138)，中性灰 (137,137,137) 保持不变。人脸有效时，提亮函数没有沿着目标脸轮廓裁切。指定角色还会保护另一张已检测脸，匹配失败或无脸时显示原画。这有助于避免旧的硬边，同时可能提亮暖墙等相似颜色。**静态结果不能证明运动白边已经消失或仍然存在。**

### 磨皮、口红和腮红

- **磨皮**　前额高频残差标准差从 3.54 降到官网 1.60，映柔 75 档为 1.49，100 档为 0.81。该处亮度变化分别为 +1.74、−0.40、−0.54。相近的纹理衰减仍可能伴随不同的明暗变化。官网图经过排版和配准，插值也会消减高频。
- **口红**　下唇同一区域的通道增量如下。珊瑚色与豆沙粉的蓝通道变化方向相反。应分别核对保亮度方式、目标色和覆盖权重，不能只拟合强度系数。
- **腮红**　左脸颊日常的红、绿、蓝通道在官网和映柔之间呈不同配比。甜橙的蓝通道都降低，幅度有差距。两款在额头对照区的各通道变化绝对值均小于 1。

| 款式 | 官网 ΔRGB | 映柔 100 ΔRGB |
| --- | ---: | ---: |
| 口红 · 珊瑚色 | −12.2 / −52.4 / −45.1 | −0.9 / −6.4 / +1.4 |
| 口红 · 西柚色 | −0.8 / −39.6 / −40.4 | −1.4 / −9.0 / −11.4 |
| 口红 · 豆沙粉 | −9.4 / −29.0 / −22.7 | −17.5 / −3.4 / +6.7 |
| 口红 · 元气橘 | −0.2 / −33.0 / −44.8 | +1.3 / −3.0 / −18.8 |
| 口红 · 复古红 | −43.3 / −78.4 / −78.8 | −25.9 / −45.3 / −32.4 |
| 腮红 · 日常 | 0.0 / −22.2 / −14.6 | +5.6 / −2.9 / +0.9 |
| 腮红 · 甜橙 | 0.0 / −16.6 / −23.6 | +4.3 / −3.0 / −6.4 |

## 逐项表

以 [Look.kt][look] 的 30 个调节项为准，后四项按 [Makeup.kt][styles] 的 19 个非空款式展开，共 45 种。默认值、总强度、成套风格和「无」不另计。表中“单”“双”指映柔单向 0～100 或双向 −50～50，均在 0 时关闭。SDK 单向中性值为 0，双向为 0.5，未设强度还可能继承素材默认值。文档间有差异时以[版本化素材参数表][keys]为准。候选映射只表示用途相近。

![单项暖色网格的变化范围](docs/beauty-response.png)

**怎样读表**　从代码分支看，17 项只做坐标形变，鼻梁同时形变和着色，其余 27 种只改变纹理或颜色。纯形变的数字为坐标渐变图上约测的最大采样偏移，单位像素。单向取 100、双向取 +50，源图 256×256，模拟脸宽 174。坐标按两个 8 位通道分别取整，单轴精度约 1 像素。热图显示纹理图上最大的通道差，不能当作位移图，也没有抖音测量值。

### 肤质 01～07

| 项目 | 映柔单开时的处理 | 字节公开参照与核验判断 |
| --- | --- | --- |
| 01 美白 · 单 | 逐像素色差、低频暖色支持、暗线和高光保护、分通道增益 | Lite 自然用 whiten，Pro 另有 warm 和多色调。提亮用途可对应，作用范围和配色待核，见[同图结果](#美白) |
| 02 磨皮 · 单 | 缩小计算引导滤波系数，按皮肤、亮度、边缘混合并保护结构 | smooth 同样以保纹理为目标。Pro 未承诺对齐主拍。无依据确认相同滤波核 |
| 03 清晰 · 单 | 邻域高频残差增强，局部眼神提亮 | 官方区分 sharp 锐化和 clear 对比度与去模糊。映柔实际更接近局部锐化，缺少独立 clear 的证据 |
| 04 红润 · 单 | 双颊中间调叠加固定偏红增量 | Lite 为 beauty_Android_rosy_lite 的 whiten。公开接口和映柔独立通道不同，范围需核验 |
| 05 法令纹 · 单 | 沿鼻翼向下外侧估计两条区域，局部填暗 | BEF_BEAUTY_SMILES_FOLDS 有同项。未查实对侧脸和纹路中心的定位方法 |
| 06 黑眼圈 · 单 | 眼下局部权重，与法令纹共用填暗公式 | BEF_BEAUTY_REMOVE_POUCH 有同项。无法确认对方是否共用公式 |
| 07 白牙 · 单 | 根据口宽、开口、唇区、亮度与红绿差筛选，再降色度和提亮。闭口测试无变化 | BEF_BEAUTY_WHITEN_TEETH 有同项。Demo 带牙齿蒙版和查找表资源，映柔没有相应专用纹理 |

### 脸型、眼鼻与嘴形 08～25

[官方功能说明][features]支持关键点定位与二维图像处理这一大类。映柔在双眼连线坐标系中构造局部位移，合成后逆向取色。以下 SDK 键默认取 Pro 版。表内 `D.` 代表完整前缀 `Internal_Deform_`。方向相同的项目仍缺少对方的位移场、正负定义、强度曲线和时序处理证据。

| 项目 | 映柔的作用与峰值 | 公开候选键 | 最需要核实的差异 |
| --- | --- | --- | --- |
| 08 自然瘦脸 · 单 | 横收脸侧并缩短下半脸，13.60 | Face_ALL_nature | 同为单向。映柔调色板也影响脸侧收缩比例，SDK 另列男神、女神 |
| 09 小脸 · 单 | 围绕面中整体收缩，7.81 | D.Face | 同为单向。需与短脸、瘦脸分开 |
| 10 窄脸 · 单 | 主要横向压缩，7.00 | D.CutFace | **Pro 双向**，Lite 单向 |
| 11 瘦颧骨 · 单 | 颧部局部横收，8.00 | D.Zoom_Cheekbone | **Pro 双向**，Lite 单向 |
| 12 下颌 · 单 | 下颌角附近收窄，10.00 | D.Zoom_Jawbone | **Pro 双向**，Lite 单向。与下巴长短分开 |
| 13 小头 · 单 | 头部缩放向头发、颈部衰减，17.20 | BEF_BEAUTY_BODY_SHRINK_HEAD | 同为单向。此图外部直线可能受影响，需测邻近背景位移 |
| 14 额头 · 双 | 眼线上方纵向位移，4.00 | D.Forehead | 同为双向。映柔没有直接跟踪真实发际线 |
| 15 大眼 · 单 | 两轴增益不同的局部放大，1.41 | D.Eye | **Pro 双向**，Lite 单向。需复核眨眼时的增益 |
| 16 瞳孔大小 · 双 | 以虹膜中心为原点缩放，1.00 | Internal_EyePupil | Pro 双向，Lite 单向。4.7.3 普通版提及抖音 30.4.0 |
| 17 眼睑下至 · 双 | 下眼睑局部纵移，2.00 | Internal_LowerEyelid | 同为双向。Lite 键为 Internal_Lower_EyeLid，需核实远侧眼 |
| 18 瘦鼻 · 单 | 鼻尖附近宽范围横向收缩，3.00 | D.NoseSize | **Pro 双向**，Lite 瘦鼻用 D.Nose，双向 |
| 19 鼻翼 · 双 | 鼻尖两侧两个局部横移区，3.00 | D.Nose | Pro 双向，Lite 用 D.NoseLean 单向。跨版本复用同名键会混淆瘦鼻与鼻翼 |
| 20 鼻梁 · 双 | 横向变形兼明暗调整。均匀暖色上仍改变 1,088 像素 | D.NoseBridge | Pro 双向，Lite 单向。公开键未说明是否还绘制高光，无法从颜色直接反推位移 |
| 21 微笑 · 单 | 嘴角附近上提，5.00 | D.MouthCorner | 同为单向。没有改动表情模型，需核对嘴角局部形状 |
| 22 嘴形 · 双 | 口周横纵缩放，2.24 | D.ZoomMouth | 候选语义为嘴巴大小，双向。不能据此认定改变唇形曲线 |
| 23 嘴巴位置 · 双 | 局部纵移，4.00 | D.MovMouth | 同为双向。需核对与人中的联动 |
| 24 嘴巴宽度 · 双 | 局部横向缩放，2.00 | Internal_MouseWidth | 同为双向。键按官方拼写保留 |
| 25 丰上唇 · 双 | 由唇厚和开口确定上唇局部位移，3.00 | D.UpperLip | Pro 双向，4.7.3 明确提到抖音 30.4.0。Lite 丰唇为上下唇合调 |

### 唇色和妆容 26～30

以下均为单向。公开资料中可核对同名选项的有口红 5、腮红 2、立体 5，共 12/19 款。其余 7 款在本次查到的表中没有可靠的一对一映射，无法据此判断抖音是否提供。

| 项目 | 映柔单开时的处理 | 公开参照与核验判断 |
| --- | --- | --- |
| 26 唇色 | 唇区按亮度与红绿差叠加固定色差 | 没有查到与独立唇色一一对应的键。不能并入口红测量 |
| 27 口红 | 唇区剔除口腔，按原亮度混合目标色 | [Multi 表][multi] 的 Internal_Makeup_Lips 及下列后缀可对应色名，配方仍有差异 |
| 珊瑚色 | 亮度系数 0.92，叠加珊瑚红 | 无后缀。下唇蓝通道增量与官网反向 |
| 西柚色 | 亮度系数 0.89，提高红色占比 | _xy。该样本绿、蓝降幅偏小 |
| 豆沙粉 | 亮度系数 0.91，低饱和偏粉 | _ds。下唇蓝通道增量与官网反向 |
| 元气橘 | 亮度系数 0.90，压低蓝色 | _yq。该样本绿色降幅偏小 |
| 复古红 | 亮度系数 0.72，压暗红唇 | _fg。该样本整体压暗幅度小于官网 |
| 28 腮红 | 在眼轴与鼻尖坐标中计算局部权重，再叠加色差 | [妆容表][makeup] 的 Internal_Makeup_Blusher 区分素材，部分支持传入 RGB |
| 日常 | 双颊柔和圆形 | Demo 的 richang 使用 UV 网格和纹理。同图亮度变化有差异 |
| 甜橙 | 横向橙色斜带 | Demo 的 tiancheng 有同类纹理。同图蓝色下降幅度有差异 |
| 蔷薇 | 纵向偏粉斜椭圆 | 未核实同款素材 |
| 知性 | 沿颧骨向外侧上扬 | 未核实同款素材 |
| 冻伤 | 两颊、鼻尖和下巴共同着色 | 未核实同款素材，不能拿晒伤代替 |
| 29 眼妆 | 经典与三种沿眼睑绘制的款式使用不同分支 | [公开分类][features]将眼影、睫毛、眼神光等分开。四个同名整套配方均未核实 |
| 经典 | 按眼宽和眼中心生成眼影、边缘色 | 合成闭眼后上眼影仍有响应 |
| 冰透 | 用四个眼睑点估计曲线，叠粉色与冷高光 | 合成闭眼时淡出为零 |
| 美拉德 | 暖棕褶皱、外眼角和下睫毛阴影 | 合成闭眼时淡出为零 |
| 韩漫 | 桃色阴影、上扬眼线和下方高光 | 合成闭眼时淡出为零。不能把“韩系眼影”认作同一套妆 |
| 30 立体 | 全部以明暗修容，无坐标位移 | [Pro 修容][makeup] 以 Internal_Makeup_Facial 和以下后缀区分 |
| 自然 | 鼻梁、苹果肌提亮，脸侧压暗 | 无后缀。光照图未公开 |
| 英俊 | 加深眉弓、鼻侧、颧下和太阳穴 | _yj。光照图未公开 |
| 水光 | 眉上、颧部和下巴提亮 | _sg。4.7.3 记载历史对齐 |
| V脸 | 通过下颌阴影营造收窄感 | _vl。微整形另有 D.VFace，二者要分别测量 |
| 减龄 | 鼻梁、苹果肌提亮和脸侧收暗 | _jl。4.7.3 记载历史对齐 |

## 十个增强开关

[Adaptive.kt](app/src/main/java/cn/lumina/player/Adaptive.kt) 的增强开关有的依赖基础强度，有的只影响跟踪或显示。不能把它们当成 10 个独立滤镜，也不能用单开无变化来判失败。以下为代码核对，未计入 45 种单项的量测。公开材料没有提供与这 10 个开关逐一相同的实装证据。

| 开关 | 映柔的计算及依赖 | 后续隔离变量 |
| --- | --- | --- |
| 分频磨皮 | 对磨皮的纹理分频处理 | 固定磨皮，比较不同尺度残差 |
| 立体补光 | 眼轴对齐的近似曲面光照，受磨皮强度控制 | 固定磨皮与光源，变化头部角度 |
| 肤色适配 | 根据局部红度修正肤色，依赖磨皮 | 固定磨皮，改变偏红程度。与美白冷暖调节分测 |
| 五官精修 | 眼部高频、眼神光、暗纹和唇纹细节，依赖相关基础项 | 每轮只设一个基础项 |
| 脸型适配 | 从脸宽、下颌、眼鼻比例计算形变增益 | 固定同一形变强度，换脸型 |
| 动态模板 | 复用轨迹上平滑的几何比例 | 固定连续序列，比较跨帧增益 |
| 防过度 | 根据比例、遮挡、侧转、裁切和高亮抑制效果 | 单项固定，改变遮挡与姿态 |
| AI 超分 | [显示阶段](app/src/main/assets/glsl/PRESENT.frag)的局部残差网络，依赖放大比例 | 固定播放尺寸和放大倍数，和清晰分测 |
| AI 分割 | [单独的人脸皮肤概率图](app/src/main/java/cn/lumina/player/RoleProcessor.kt)，256×256、六类中取面部皮肤 | 测局部肤质和遮挡。只开美白时目标脸边缘不参与提亮权重 |
| 祛瑕疵 | 邻域暗点、红点和暗纹处理，依赖相关基础强度 | 分开测磨皮和暗纹。不能因旧素材也叫 clean 就认定同算法 |

## 复现

环境参见[桌面回放依赖](BUILD.md#美白单项回放)。本次使用 MediaPipe 0.10.32、OpenCV 5.1.0、Mesa 25.0.7 llvmpipe OpenGL ES 3.2。以下路径取未使用的新目录，测量输出放仓库外。两套工具均不联网。

### 合成输入

```sh
python3 tools/probe_beauty.py /tmp/suyan-probe --maps
python3 tools/check_skin_edges.py
python3 tools/check_youth.py
```

[合成测试](tools/probe_beauty.py)用固定正脸、眼睑、口腔和三层模拟蒙版直接送入生产 GLSL，绕过真实检测与时序。标准底色，自然瘦脸单独置自然调色板，附加增强关闭。纹理图、均匀暖色图、XY 坐标图各测五档。单向 0/25/50/75/100，双向 −50/−25/0/+25/+50。

- 45 × 3 × 5 共 **675 条**。135 次零档逐字节还原，45 种正端点在纹理图上均有效且两两不同，9 个双向项在纹理图上均产生五种不同输出。17 个纯形变的所有档位均保持纯色不变。
- response.csv 依次记录 Knob 序号、款式编号、名称、图案、档位、变化像素数、最大通道差、全图通道平均绝对差和可测的最大位移。可选 --maps 输出纹理图上每个像素最大的通道绝对差。
- 附加测试只变开合参数，固定纹理和蒙版。按 Portrait.kt 的 0.15 开合权重下限模拟闭眼，经典眼妆仍改变 1,660 像素，其他三款为 0。闭口时白牙为 0。不能据此推断真实眨眼时的连续性。

### 公开样图

[样图工具](tools/probe_beauty_reference.py)只接受下列官方原始 PNG，读取前校验摘要。下载使用公开 CDN，无需使用用户素材。在仓库根目录执行，先准备桌面回放依赖及 Kotlin 调试类。

```sh
./gradlew compileDebugKotlin
out="$(mktemp -d)"
base="https://portal.volccdn.com/obj/volcfe/cloud-universal-doc"
for id in 135ea41f4827779c2747629a5be53191 e99dbef94c2c3853eaabdab724f1bdb0 b772ae413bb5ca1ef2e335d08bb473c3 51eb21310ae65d30e1f4d63e4deffa1a
do
    curl -fLsS "$base/upload_$id.png" -o "$out/$id.png" || exit 1
    python3 tools/probe_beauty_reference.py "$out/$id.png" "$out/$id.csv" || exit 1
done
```

顺序为[磨皮][smoothpic]、[美白][whitepic]、[口红][lippic]、[腮红][blushpic]。每组按列分图、去底部标签。用 LK 光流匹配角点，RANSAC 拟合全局平移、旋转和等比缩放，剔除偏差超过 1.5 像素的点。美白三列分别有 372、289、280 个内点，共用原图 490 个角点。只比较固定区域的统计值，没有对五官单独变形。坐标以画面左上角为原点，具体矩形在脚本 REGIONS。高频指标为灰度减去 σ=2 像素高斯低通后的标准差。四张图共 11 个参照列、300 条区域记录，包含同一条映柔美白曲线分别与三张展示图比较。

**下一步仍只做美白。** 首先用多组静态色卡、不同肤色和近肤色背景验证亮度与色偏能否分别控制。要保留目标脸轮廓穿过均匀色面时不产生亮暗分界的回归测试。若可合法使用对应版本的 SDK，可直接用图片模式逐档离线输出，分别记录普通版、Pro 版和素材版本。对抖音客户端的确认仍需明确版本与入口的单项证据。单张宣传图、静态测试和 SDK 资源名都不能验收转动、遮挡、多人切换、8 Gen 2 帧耗时或抖音实现一致性。

[overview]: https://docs.volcengine.com/docs/intelligent-beautification-effects/sdk-overview?lang=zh
[log]: https://docs.volcengine.com/docs/intelligent-beautification-effects/update-log?lang=zh
[features]: https://docs.volcengine.com/docs/intelligent-beautification-effects/product-features?lang=zh
[face]: https://docs.volcengine.com/docs/intelligent-beautification-effects/face-detection-and-analysis?lang=zh
[keys]: https://docs.volcengine.com/docs/intelligent-beautification-effects/detailed-explanation-of-beauty-and-micro-plastic-surgery-creatives-v4-71-and?lang=zh
[makeup]: https://docs.volcengine.com/docs/intelligent-beautification-effects/creatives-key-correspondence-description-421-and-above?lang=zh
[multi]: https://docs.volcengine.com/docs/intelligent-beautification-effects/detailed-explanation-of-beauty-and-micro-plastic-surgery-materials-v4-90-and?lang=zh
[dy]: https://www.douyin.com/downloadpage/app
[demo]: https://docs.volcengine.com/docs/intelligent-beautification-effects/demo-experience?lang=zh
[smoothpic]: https://portal.volccdn.com/obj/volcfe/cloud-universal-doc/upload_135ea41f4827779c2747629a5be53191.png
[whitepic]: https://portal.volccdn.com/obj/volcfe/cloud-universal-doc/upload_e99dbef94c2c3853eaabdab724f1bdb0.png
[lippic]: https://portal.volccdn.com/obj/volcfe/cloud-universal-doc/upload_b772ae413bb5ca1ef2e335d08bb473c3.png
[blushpic]: https://portal.volccdn.com/obj/volcfe/cloud-universal-doc/upload_51eb21310ae65d30e1f4d63e4deffa1a.png
[look]: app/src/main/java/cn/lumina/player/Look.kt
[styles]: app/src/main/java/cn/lumina/player/Makeup.kt
[frag]: app/src/main/assets/glsl/FINAL_FRAG.frag
