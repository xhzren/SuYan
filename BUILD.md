# 构建和安装映柔 0.34.1

[项目首页](README.md) · [开发指南](DEVELOPMENT.md)

仓库名称为 SuYan，Android Studio 工程名为 Lumina，手机桌面名称为映柔。唯一的应用模块为 `:app`，包名为 `cn.lumina.player`，版本名为 `0.34.1`，版本号为 `64`。[最新正式安装包](https://github.com/xhzren/SuYan/releases/latest)可覆盖同签名旧版。仓库维护者按第 4 节完成构建和发布。

## 1. 准备环境

| 组件 | 本版配置 |
| --- | --- |
| JDK | 17，命令行与 Android Studio 的 Gradle JDK 使用同一版本 |
| Android SDK | Platform 35、Build Tools 34.0.0、Platform Tools。下文的签名示例另用 Build Tools 35.0.0 |
| 构建系统 | Gradle Wrapper 8.10.2、Android Gradle Plugin 8.7.3、Kotlin 2.0.21 |
| Android 设备 | Android 8.0（API 26）及以上，OpenGL ES 3.0。推荐先用 arm64 真机 |
| ABI | arm64-v8a、armeabi-v7a、x86、x86_64 |

在 Android Studio 的 SDK Manager 安装所需组件。使用命令行工具时也可以执行以下命令，按提示接受适用的 SDK 许可。

```sh
sdkmanager "platforms;android-35" "build-tools;34.0.0" "build-tools;35.0.0" "platform-tools"
```

把 `JAVA_HOME` 指向 JDK 17，把 `ANDROID_HOME` 指向 Android SDK 根目录，并将 `$ANDROID_HOME/platform-tools` 加入 PATH。也可在项目根目录的 `local.properties` 中设置 `sdk.dir`，只在本机保存。

## 2. 获取项目

```sh
git clone https://github.com/xhzren/SuYan.git
cd SuYan
java -version
./gradlew --version
```

Windows PowerShell 将下文的 `./gradlew` 替换为 `.\gradlew.bat`。Android Studio 用户可直接打开含 `settings.gradle` 的目录，等待 Gradle 同步完成后选择 app 运行。

首次运行 Wrapper 会从 Gradle 下载发行包，依赖从 Google Maven 和 Maven Central 解析。Gradle 发行包校验值已写入 [Wrapper 配置](gradle/wrapper/gradle-wrapper.properties)。人脸检测、角色识别、自拍分割模型、补帧权重和计算图已随仓库提供，无需另行下载模型、申请 SDK 密钥或安装 Python。可在 Linux 上执行 `sha256sum -c SHA256SUMS`，在 macOS 上执行 `shasum -a 256 -c SHA256SUMS`，核对 Wrapper JAR 和模型文件。

## 3. 测试和调试安装

```sh
./gradlew testDebugUnitTest assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n cn.lumina.player/.MainActivity
```

| 产物 | 路径 |
| --- | --- |
| 调试 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 单元测试报告 | `app/build/reports/tests/testDebugUnitTest/index.html` |
| JUnit XML | `app/build/test-results/testDebugUnitTest/` |

调试版和正式版包名相同。使用不同证书构建的 APK 无法互相覆盖。已有正式版时，建议先用另一台测试设备或模拟器。卸载应用会丢失其本地设置和播放记录。

安装后打开一段本地 SDR 视频，选择「高级」。右上角出现「✦ 高级」代表存在可用的人脸轨迹。参照[三套风格参数](STYLES.md)核对高级的美拉德眼妆 45、童真的美白 70 和经典的嘴巴宽度 −5。在美颜底栏依次选择冰透、元气橘、冻伤和水光。调低口红强度，切到「无」后选回元气橘并重启，确认四项读数保留。左右滑动底栏检查其余分类。点回转箭头应恢复高级和美拉德眼妆 45。窄屏可左右滑动风格栏，检查其余四种预设。点对比切换到双屏，再点一次进入水平轴，拖动白线、双指放大、单指平移，再点左侧还原。完整检查步骤见[开发指南](DEVELOPMENT.md)。

## 4. 构建和签名正式版

### 一次完成签名、打包和发布

本地使用 Python 3.10 及以上、JDK 17、Android Build Tools 35.0.0、GnuPG、GNU sha256sum、Git、curl 和 GitHub CLI。GitHub 侧需要仓库写入权限以及可运行的 Actions。先在仓库外准备原恢复码文件。已有原密钥库时可改设第 4.3 节的两个文件路径变量。所有变量只填写路径。

```sh
export LUMINA_RECOVERY_FILE="$HOME/SuYan-recovery.txt"
python3 -m unittest tools.test_release
python3 tools/release.py
```

默认只在本机运行。脚本核对 `SHA256SUMS`、运行单元测试、生成 Release APK、检查原证书、执行对齐和签名，并验证 APK 包名、版本、ZIP、16 KB 对齐及 v2/v3 签名。产物为 `app/build/outputs/apk/release/SuYan-版本号.apk` 和同名 `.apk.sha256`。临时解密目录在签名后清理。已缓存 Gradle 依赖时可加 `--offline`。

发布应用新版本时先递增版本名及版本号，完成测试、更新文档、提交并推送 `main`。确认工作区干净后执行以下命令。发布说明文件为准备公开的 Markdown，可放在仓库外，省略 `--notes` 时使用最新提交标题。

```sh
python3 tools/release.py --publish --notes "$HOME/release-notes.md"
```

- [发布脚本](tools/release.py)核对本地与远端主分支、APK 内的 Git 提交号和已发布的版本号。标签使用 `v版本号`，遇到已有标签即停止。不要用这个命令重新发布已存在的版本。
- 签名只在构建机上完成。脚本在独立的 `apk` 分支写入正式 APK 和校验文件。以固定提交地址下载并比对两个文件，再为原始源码提交创建 GitHub Release。普通 Git 单文件上限为 100 MiB。只需源码时可用 `git clone --single-branch --branch main https://github.com/xhzren/SuYan.git`。
- [附件工作流](.github/workflows/attach-apk.yml)在发布事件触发后，从发布说明的固定地址下载文件并校验签名、包名、版本号、SHA-256 和 ZIP 对齐。工作流只使用 GitHub 自带的短期令牌，不需要恢复码或私钥。脚本等待并核对两个正式附件的大小和摘要。单独推送源码不会触发签名或发布。
- 若 Release 已创建但附件未齐，可在 [Actions](https://github.com/xhzren/SuYan/actions/workflows/attach-apk.yml) 手动运行并填写已有标签，或执行下列命令。已有同名附件需要摘要一致才会保留，内容冲突会停止。不要删除标签或覆盖已经发布的安装包。

```sh
gh api --method POST repos/xhzren/SuYan/dispatches -f event_type=attach-suyan-apk -f 'client_payload[tag]=v0.34.1'
```

### 4.1 发布配置

要让已安装的映柔继续接收覆盖更新，保留包名 `cn.lumina.player`，使用原签名密钥，并在 [app/build.gradle](app/build.gradle) 中递增 `versionCode`。0.34.1 使用 64，后续发布请使用大于 64 的版本号。

| 配置项 | 0.4.0 至 0.34.1 的发布配置 |
| --- | --- |
| 密钥库文件 | `personal.p12`，类型为 `PKCS12` |
| 密钥别名（Key alias） | `lumina` |
| 密钥类型 | RSA 3072 位 |
| APK 签名方案 | v2、v3 |
| 签名证书 SHA-256 | `497b7716ec0ee11ddbd02e8a3f20d1866464b1c55d34b29995b8520734375e02` |

### 换环境恢复签名

仓库中的[公开证书](signing/lumina-release.crt)用于核对原签名。[签名备份](signing/lumina-signing.tar.asc)包含原密钥库 `personal.p12` 和签名口令文件 `key.pass`，整个归档由 GnuPG 加密。**恢复码文件 `SuYan-recovery.txt` 由密钥持有人单独保管**。拿到恢复码的人可以使用这份公开备份签发应用更新，请把它保存在密码管理器或受控的离线存储中。

在可信设备上安装 GnuPG 2.4 或更新版本。用安全方式把恢复码文件放到仓库外，例如 `$HOME/SuYan-recovery.txt`。下例在项目根目录用 Bash 运行，适用于 Linux 和 macOS。已有 `$HOME/.lumina-signing` 目录时，命令会停止以避免覆盖。

```bash
(
  set -eo pipefail
  umask 077
  RECOVERY="${LUMINA_RECOVERY_FILE:-$HOME/SuYan-recovery.txt}"
  DEST="$HOME/.lumina-signing"
  BACKUP=signing/lumina-signing.tar.asc
  test -s "$RECOVERY" || { echo "找不到恢复码文件" >&2; exit 1; }
  mkdir -m 700 "$DEST"
  gpg --batch --no-symkey-cache --pinentry-mode loopback \
    --passphrase-file "$RECOVERY" --decrypt "$BACKUP" |
    tar -xf - -C "$DEST" personal.p12 key.pass
  chmod 600 "$DEST/personal.p12" "$DEST/key.pass"
  echo "签名文件已恢复到 $DEST"
)
```

若因恢复码错误而失败，检查恢复目录是否为空。空目录可用 `rmdir "$HOME/.lumina-signing"` 移除后重试。恢复成功后运行第 4.2 和 4.3 节。核对 APK 签名证书指纹后，再停用原环境。若原来已有密钥库，也可以直接使用它，跳过恢复步骤。

恢复码与 APK 签名口令用途不同。恢复码只用于解开备份。请勿提交恢复码、解密后的归档、密钥库或口令。若缺少恢复码和原密钥库，仍可按第 3 节构建调试版。新建同名密钥无法覆盖安装原版。

### 4.2 构建未签名 APK

在项目根目录运行以下命令。Gradle 默认生成 `app/build/outputs/apk/release/app-release-unsigned.apk`，不会自动读取签名文件。

```sh
./gradlew assembleRelease
```

用 Android Studio 签名时，进入 **Build → Generate Signed Bundle / APK → APK**。在 **Key store path** 选择已有的 `personal.p12`，**Key alias** 填 `lumina`，在密码栏输入原口令，选择 `release`。使用命令行时按下一节操作。

### 4.3 命令行签名和校验

在项目根目录使用 Bash。示例默认从终端读取口令。若密钥库保存在其他位置，提前设置 `LUMINA_KEYSTORE` 为密钥库的绝对路径。若由可信的构建环境提供口令文件，可把 `LUMINA_PASS_FILE` 设为该文件的绝对路径，只需一行原口令。本项目的密钥库和私钥共用该口令，签名时只指定一次 `--ks-pass`。两个变量都只填写路径。使用第 4.1 节恢复的文件时，先执行以下两行。其他环境按实际存放位置调整。交互输入口令时跳过第二行。

```sh
export LUMINA_KEYSTORE="$HOME/.lumina-signing/personal.p12"
export LUMINA_PASS_FILE="$HOME/.lumina-signing/key.pass"
```

接着执行以下命令。

```bash
(
  set -eo pipefail
  BT="${ANDROID_HOME:?请先设置 ANDROID_HOME}/build-tools/35.0.0"
  OUT=app/build/outputs/apk/release
  KEYSTORE="${LUMINA_KEYSTORE:-$HOME/.lumina-signing/personal.p12}"
  KEY_ALIAS=lumina
  EXPECTED=497b7716ec0ee11ddbd02e8a3f20d1866464b1c55d34b29995b8520734375e02

  list_args=()
  sign_args=()
  if [[ -n "${LUMINA_PASS_FILE:-}" ]]; then
    list_args=(-storepass:file "$LUMINA_PASS_FILE")
    sign_args=(--ks-pass "file:$LUMINA_PASS_FILE")
  fi

  cert=$(keytool -J-Duser.language=en -list -v -storetype PKCS12 \
    -keystore "$KEYSTORE" -alias "$KEY_ALIAS" "${list_args[@]}" |
    awk '$1 == "SHA256:" && !seen++ {gsub(/:/, "", $2); print tolower($2)}')
  if [[ "$cert" != "$EXPECTED" ]]; then
    echo "密钥库的证书指纹不符，已停止签名。" >&2
    exit 1
  fi

  "$BT/zipalign" -f -P 16 4 "$OUT/app-release-unsigned.apk" "$OUT/app-aligned.apk"
  "$BT/apksigner" sign --ks "$KEYSTORE" --ks-type PKCS12 --ks-key-alias "$KEY_ALIAS" \
    "${sign_args[@]}" --v4-signing-enabled false \
    --out "$OUT/app-release.apk" "$OUT/app-aligned.apk"
  report=$("$BT/apksigner" verify --verbose --print-certs "$OUT/app-release.apk")
  printf '%s\n' "$report"
  actual=$(printf '%s\n' "$report" |
    awk -F ': ' '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print tolower($2)}')
  if [[ "$actual" != "$EXPECTED" ]]; then
    echo "APK 的签名证书不符，请勿安装或发布。" >&2
    exit 1
  fi
  "$BT/zipalign" -c -P 16 4 "$OUT/app-release.apk"
  echo "签名及对齐校验通过，文件为 $OUT/app-release.apk"
)
```

如果使用交互方式，`keytool` 和 `apksigner` 会分别提示输入口令。看到校验通过的提示后，可用 `adb install -r app/build/outputs/apk/release/app-release.apk` 覆盖安装。若签名不匹配，先检查原密钥库和旧 APK 的证书指纹。

分发前请阅读[权重许可](app/src/main/assets/licenses/Framegen-weights.txt)，即使关闭补帧功能，APK 仍包含受限权重。

## 0.34.1 构建核对

版本号 64。沿用 0.34.0 的签名、语音模型和翻译引擎，不增加权限或依赖。运行 `./gradlew :speech:testDebugUnitTest --tests cn.lumina.speech.PlaybackTest` 单独核对多音轨选择、相位抵消、01:08 中途开启、跳转与跨段显示。正式发布仍运行完整测试和打包流程，见第 4 节。

## 0.34.0 构建核对

版本号 63。普通 Gradle 构建使用仓库中的 ARM64 翻译程序和动态库，无需 NDK、模型或 API 密钥。应用最低版本保持 Android 8，翻译子进程要求 Android 9 和 arm64-v8a。仍需提取原生库，保留清单与 Gradle 的对应设置。安装包不包含 GGUF 权重。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest assembleRelease
python3 -m unittest discover -s tools -p 'test_*.py'
```

若修改 [C 语言程序](translation/native/translate.c)，在 Linux x86_64 设置 `ANDROID_NDK_HOME` 指向 NDK r29，运行 `python3 tools/build_translation.py`。可传入 `--cache 目录` 复用已校验的归档和头文件。工具使用 [llama.cpp b13866](https://github.com/ggml-org/llama.cpp/releases/tag/b13866) 的 Android arm64 发行包，核对 SHA-256，按需取头文件，裁去调试信息并编译 PIE 程序。保留上游 MIT 许可和 16 KiB 页对齐。修改后检查差异并重新核对 `SHA256SUMS`。正式发布还会逐字节检查 APK 中的 6 个翻译文件及许可，拒绝包含 GGUF 的安装包。

验收时按[操作说明](README.md#离线字幕翻译)分别检查插件停用、缺少模型、错误文件、取消安装、双语切换、切换片源及退出后台。验证翻译进程未持续运行，并在真机复核美颜帧率。详见[版本记录](DEVELOPMENT.md#0340-离线字幕翻译)。

## 0.33.0 构建核对

版本号 62。小窗使用现有 GLES 显示通道和权限，不增加模型或依赖。按第 4 节签名发布。桌面检查环境见[回放测试](README.md#桌面回放测试)。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest tools.test_release
python3 tools/verify_shaders.py
python3 tools/check_display.py
python3 tools/check_capture.py
python3 tools/check_layer.py
python3 tools/check_delay.py
python3 tools/check_debug.py
python3 tools/check_whitening.py
```

重点检查 `PreviewComparisonTest`、`ComparisonTest` 和 `PreviewTouchTest`。用竖屏应用内的横版选区核对双屏方向，缩小到最窄后拖动白线两端，再放大、打开调妆面板和切换延迟。Android 14 及以上在透传时点通知「开启对比」，确认原应用不再收到手势，关闭对比后不会自行恢复透传。详见[本版记录](DEVELOPMENT.md#0330-小窗画面对比)。

## 0.32.0 构建核对

版本号 61。使用现有 Media3、TinyASR 可执行文件和语言模型。清单注册 `PluginApplication`，无新增系统权限。字幕由插件适配层动态挂载，不要求替换播放器或修改渲染代码。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest assembleRelease
python3 -m unittest discover -s tools -p 'test_*.py'
```

检查合并清单的应用类、未导出的转写页和四个 ABI。若将来开启 R8，请复核 [PlaybackBinding](app/src/main/java/cn/lumina/player/plugins/PluginApplication.kt) 的唯一实例字段约定与实际 Release 产物。用正式包分别测试插件停用、启用但字幕关闭、开启字幕、拖动、倍速、切换语言、横竖屏、编辑面板、切片源及返回首页。网络文件单独检查二次读取确认。详见[本版验证](DEVELOPMENT.md#0320-美颜播放器字幕)。

## 0.31.1 构建核对

版本号 60。沿用原有模型、权限和构建依赖。运行以下命令检查单元测试、正式包、着色器和美白颜色响应。后两项需要 [Linux 桌面回放环境](README.md#桌面回放测试)。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest :plugins:test :plugin-host:test assembleRelease
python3 -m unittest tools.test_release
python3 tools/verify_shaders.py
python3 tools/check_whitening.py
```

**逐帧对照**　先设置 `VIDEO` 为本地 SDR 视频路径，按桌面回放说明安装 FFmpeg、设置 `LUMINA_ORT_JAR`。只开自然美白 100，启用同帧 AI 肤色采样。使用同一构建的 Kotlin 类与回放脚本。输出目录不能已存在。

```sh
./gradlew :app:compileDebugKotlin
work=$(mktemp -d)
python3 tools/replay.py "$VIDEO" "$work/local" --whiten-only 100 --source-pts --sample-ms 60 --skin --whiten-report
python3 tools/replay.py "$VIDEO" "$work/live" --whiten-only 100 --source-pts --sample-ms 60 --skin --whiten-report \
    --capture-filter --check-layer --delay-one-frame --miss-cycle 24 4
```

第二条模拟悬浮分析采样、晚一帧拿到检测结果，并在每 24 帧的最后 4 帧注入漏检。去掉 `--miss-cycle 24 4` 可单测延迟。22 组主测试使用第一条加 `--capture-filter`。可加 `--whiten-tone cool`、`pink` 或 `legacy` 分别复核其他色调。指定角色用 `--role-frames` 传入该片中清晰单人参考帧的序号。

`--whiten-report` 输出 `tracking.csv` 和 `whitening.csv`，跳过 PNG。后者依次记录毫秒、切镜、网格或侧脸区域是否有效、美白有效强度系数、新旧两次渲染的平均提亮量与跳变面积百分比（各组均旧值在前）。详见[测试定义和限制](DEVELOPMENT.md#0311-美白时序稳定性)。保留同帧多档截图测试时单独运行 `--whiten-steps`，两者不能同时使用。

以下命令按报告复核每段视频的跳变面积，首帧和切镜不计入相邻帧比较。

```sh
python3 - "$work/local/whitening.csv" "$work/live/whitening.csv" <<'PY'
import csv, statistics, sys
for name in sys.argv[1:]:
    with open(name) as report:
        rows = list(csv.DictReader(report))
    pairs = [r for r in rows[1:] if r['cut'] == '0']
    print(name, len(rows), '帧', len(pairs), '对')
    if not pairs:
        continue
    for tag in ('old', 'new'):
        area = [float(r[tag + '_area_pct']) for r in pairs]
        print(tag, '平均 %.4f%%' % statistics.mean(area), '峰值 %.4f%%' % max(area),
              '超过 0.5%% 的有 %d 对' % sum(x > .5 for x in area))
PY
```

## 0.31.0 构建核对

版本号 59。转写页使用与主应用相同的 Media3 ExoPlayer 1.5.1。无需增加权限或重新安装语言模型。正常打包使用仓库内四种 ABI 的程序。如更改识别代码，按 [TinyASR 构建说明](speech/cli/) 准备 GNU patch、Rust 和 NDK，重新编译并更新根目录 SHA256SUMS。上游源码归档保持原样。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest discover -s tools -p 'test_*.py'
```

在「设置 → 插件中心 → TinyASR 语音转写」选择日语并打开本地文件。检查首帧、等待及取消等待、点句跳转、无对白时清空字幕、横竖屏切换和中途取消。核对导出 SRT 与预览时间，特别检查短句和片尾。[验证结果和待测项](DEVELOPMENT.md#0310-日语识别与字幕预览)

## 0.30.1 构建核对

版本号 58，沿用原签名和第 4 节的发布流程。无需新增权限或模型。小窗与全屏共用 `PRESENT.frag`，注意同时运行 Kotlin 测试和桌面 GLES 显示验证。命令在仓库根目录执行，桌面环境同[美白单项回放](#美白单项回放)。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest tools.test_release
for name in check_display check_capture check_layer check_delay check_debug
do
    python3 "tools/$name.py" || exit 1
done
```

在 Android 14 及以上设备分别检查直接预览、框选和全屏透传。缩小后再放大，查看「调试显示 → 帧率与耗时」的渲染尺寸，确认系统返回先恢复映柔控制栏。详见[开发记录](DEVELOPMENT.md#0301-小窗原始分辨率与系统返回)。

## 0.30.0 构建核对

版本号 57。沿用第 4 节原签名和四个 ABI 的发布流程。最低系统仍为 Android 8。新增的无障碍服务组件通过 `values-v34` 仅在 Android 14 及以上可用。核对清单中该服务由系统的 `BIND_ACCESSIBILITY_SERVICE` 权限保护，声明可执行手势且不检索窗口内容。安装后服务默认关闭。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest tools.test_release
for name in check_capture check_layer check_display check_delay
do
    python3 "tools/$name.py" || exit 1
done
apk=app/build/outputs/apk/release/app-release-unsigned.apk
aapt dump xmltree "$apk" AndroidManifest.xml | grep -A10 PreviewTouchService
config=$(aapt dump --values resources "$apk" | awk -F'"' '/resource .*:xml\/preview_touch: t=/{getline; print $2; exit}')
aapt dump xmltree "$apk" "$config"
```

桌面 GLES 工具沿用[美白单项回放](#美白单项回放)环境。完整交互验收还需支持单应用共享的 Android 14 及以上设备，见[触控回归步骤](DEVELOPMENT.md#0300-小窗全屏触控透传)。

## 0.29.0 构建核对

版本号 56。主包内新增 Kotlin 插件 `:plugins:tinyasr` 与 Android 库 `:speech`。常规 Gradle 构建使用仓库内的四个 ABI 预编译命令行程序和语音检测模型，无需 Rust、NDK 或语言模型。语音转写的语言模型由用户在使用时下载或导入。变更引擎时按[命令行程序构建说明](speech/cli/)重建，并更新 `SHA256SUMS`。

```sh
sha256sum -c SHA256SUMS
./gradlew :plugins:test :speech:testDebugUnitTest
./gradlew testDebugUnitTest assembleRelease
unzip -l app/build/outputs/apk/release/app-release-unsigned.apk | grep tinyasr
```

确保四个 ABI 下均有 `libtinyasr_srt.so`，安装时由系统提取到应用原生库目录，保留主模块的 `useLegacyPackaging`。检查 `SpeechActivity` 未对外导出，权限列表与 0.28.2 相同。安装后按[转写回归步骤](DEVELOPMENT.md#0290-tinyasr-语音转写)核对模型导入和字幕导出。

## 0.28.2 构建核对

版本号 55。使用第 4 节的正式签名与发布步骤。桌面依赖同[美白单项回放](#美白单项回放)。下列命令在仓库根目录执行，`VIDEO` 指向本地 SDR 片段，长边不超过 1920。输出目录放在仓库外。

```sh
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest tools.test_release
for name in verify_shaders check_small_face check_whitening check_skin_edges check_adaptive check_forehead check_layer check_youth check_display
do
    python3 "tools/$name.py" || exit 1
done
out="$(mktemp -d)"
python3 tools/probe_beauty.py "$out/probe" --maps
python3 tools/replay.py "$VIDEO" "$out/small" --small-face-only 100 --sample-ms 60
```

`--small-face-only` 接受 0～100 整数，在 Kotlin 网格处理前清空其他滑杆和妆容，关闭增强。不与预设、美白单项或妆容选项混用。开启 `--role-frames` 时按[角色回放说明](HD_STABILITY.md#离线复测)配置桌面 ONNX Runtime。单项结果见[开发记录](DEVELOPMENT.md#0282-小脸分区形变)。

## 0.28.1 构建核对

版本号 54。保留 0.28.0 的全部插件工程、权限和签名。美白查找表由 GLES 在当前渲染上下文内生成，无新增模型、密钥、网络接口或商业依赖。执行第 4 节正式版流程，附加测试使用[桌面回放环境](#美白单项回放)。

```sh
./gradlew testDebugUnitTest :plugin-host:test :plugins:test assembleRelease
python3 -m unittest tools.test_release
python3 tools/check_whitening.py
python3 tools/check_skin_edges.py
python3 tools/check_adaptive.py
python3 tools/check_forehead.py
python3 tools/check_layer.py
python3 tools/check_youth.py
out="$(mktemp -d)"
python3 tools/probe_beauty.py "$out/probe" --maps
python3 tools/probe_beauty_reference.py "$WHITE_CHART" "$out/tones.csv" --skin --match-tones
```

`WHITE_CHART` 指向[公开美白示例 PNG](https://portal.volccdn.com/obj/volcfe/cloud-universal-doc/upload_e99dbef94c2c3853eaabdab724f1bdb0.png)的本机文件。测试脚本会核对摘要。只比较自然色调时省略 `--match-tones`。回放脚本 `tools/replay.py` 支持 `--whiten-tone natural|cool|pink|legacy`，与 `--whiten-only 100 --skin` 搭配可以保持其他滑杆为零。复核移动边界、零档、同框第二人和旧版结果，详见[测试记录](DEVELOPMENT.md#0281-本地美白色调)。

## 0.28.0 构建核对

版本号 53。仅 `:app` 生成 APK，继续用原签名。插件接口、运行管理、目录和两个内置插件均为 Kotlin/JVM 库，使用 JDK 17，无需单独安装。模块关系见[插件指南](PLUGINS.md)。

```sh
./gradlew testDebugUnitTest :app:assembleDebug assembleRelease
./gradlew :plugin-host:test :plugins:test :app:testDebugUnitTest --tests cn.lumina.player.PluginAdapterTest
```

根任务 `testDebugUnitTest` 包含各插件模块的 `test`。JVM 库的报告在各模块的 `build/reports/tests/test/index.html`。核对主包的权限与上版相同，两个插件 Activity 都是内部页面。按[插件回归步骤](DEVELOPMENT.md#0280-内置插件中心)检查默认停用和取消写入。

## 0.27.1 构建核对

版本号 52，沿用原签名、模型和权限。执行 `./gradlew testDebugUnitTest assembleRelease`，离线环境需提前缓存依赖。单独检查恢复逻辑可运行 `./gradlew :app:testDebugUnitTest --tests cn.lumina.player.PreviewRecoveryTest`。补充运行 `python3 tools/check_capture.py`、`python3 tools/check_delay.py`、`python3 tools/check_layer.py`。在 Android 14 以上使用真实单应用共享按[恢复流程](DEVELOPMENT.md#0271-切回视频应用后恢复小窗)复测。

## 0.27.0 构建核对

版本号 51。继续使用原签名、现有 SDK、模型和数据格式，无新增依赖或权限。导航和手势的单元测试随标准构建执行。人脸模型采用只读文件映射，需保留 `androidResources.noCompress` 的 `task` 项，使用 `unzip -lv` 检查 APK 中 `assets/face_landmarker.task` 的压缩方式为 `Stored`。

```sh
./gradlew --offline --max-workers=2 testDebugUnitTest assembleDebug assembleRelease
python3 -m unittest discover -s tools -p 'test_release.py'
sha256sum -c SHA256SUMS
```

离线构建需要已缓存依赖，初次构建去掉 `--offline`。核对四个主页面、子页返回和播放器快捷入口。分别在 Android 8～9、10 以上测试兼容框选，在 Android 14 以上测试应用框选和直接预览，参见[小窗验收步骤](DEVELOPMENT.md#0270-底部导航与悬浮小窗缩放)。

## 0.26.1 构建核对

版本号 50。沿用原签名、模型和角色数据格式。执行上一节的正式版流程。单项回放使用 [0.26.0 的桌面环境](#美白单项回放)，指定角色还需要 ONNX Runtime Java 1.20.0。更新 Kotlin 后先重新编译，确保 `MeshStream.java` 和 `replay.py` 使用同一版协议。

```sh
./gradlew --offline --max-workers=3 testDebugUnitTest assembleRelease
python3 -m unittest tools.test_release
sha256sum -c SHA256SUMS
python3 tools/verify_shaders.py
for check in skin_edges layer forehead adaptive debug capture display delay youth
do
    python3 "tools/check_$check.py" || exit 1
done

export LUMINA_ORT_JAR=/path/to/onnxruntime-1.20.0.jar
python3 tools/replay.py "$SOURCE" "$OUT/common" --skin --source-pts --whiten-only 100
python3 tools/replay.py "$SOURCE" "$OUT/role" --skin --source-pts --whiten-only 100 --role-frames 80 12 42
```

- 参考帧号从 0 开始，示例适用于本次原片。换片要重新选择单人清晰帧。临时角色只在内存中建档。两次命令均可追加 `--whiten-steps "$OUT/pairs.csv"`，表格按[滑杆录屏步骤](#仅开美白的滑杆录屏)生成。
- 对照 `tracking.csv` 的时间戳、`detected` 和 `faces`。单人连续匹配且无其他人保护区域时，比较同档 PNG 解码后的 RGB。用 `steps` 核对录屏对应档位。未匹配帧与解码原片比对。另测双人同框时选中人物、另一张脸和切镜后的原画，避免只看整幅平均值。
- 角色自动调参可用单人恒定帧率短片执行 `python3 tools/check_plans.py "$CLIP" --refs 0 7 12 --center 13 --style TEXTURE`。真机还须核对方案预览、选用后播放、悬浮窗、预渲染和导出。详见[本版实测](DEVELOPMENT.md#0261-统一角色美白)。

## 0.26.0 构建核对

对应版本号 49。安装和签名流程不变。先执行 `./gradlew --offline --max-workers=3 testDebugUnitTest assembleRelease`、`python3 -m unittest tools.test_release` 和 `sha256sum -c SHA256SUMS`。离线构建要求依赖已缓存，首次构建去掉 `--offline`。

### 美颜单项静态测试

在下列桌面回放环境中，按[单项测试说明](BEAUTY_AUDIT.md#复现)运行。合成图测试只需 Python 依赖及 Mesa EGL，公开样图测试另需 JDK 17 和当前源码编译的 Kotlin 调试类。两者均不需要视频、签名或 Android 设备，不参与正式版打包。

### 美白单项回放

在已安装 Mesa EGL、Python、NumPy、OpenCV、MediaPipe、PyOpenGL、FFmpeg 和 JDK 17 的 Linux 测试机上执行。使用原始 SDR 视频，长边不超过 1920，结果目录放在仓库外，子目录不能已存在。每档写入全部 PNG 帧和跟踪表，长片可先取短片。

```sh
./gradlew compileDebugKotlin
for level in 0 25 50 75 100
do
    python3 tools/replay.py "$SOURCE" "$OUT/$level" --source-pts --skin --whiten-only "$level"
done
python3 tools/check_skin_edges.py
```

`--source-pts` 用 ffprobe 的显示时间戳，首帧归零，毫秒取整后须严格递增。`--whiten-only` 禁止套用其他风格和妆容。自 0.26.1 起可与 `--role-frames` 一起使用。该选项在网格计算前清空其他滑杆，用标准底色并关闭附加增强。`--skin` 仍完整执行可用的同帧分割，便于检查分割边缘对输出有无影响。应用内已有设置和 AI 分割策略不变。

### 仅开美白的滑杆录屏

[逐帧工具](tools/whitening_sweep.py) 需要 NumPy、OpenCV 和前面生成的 100 档 PNG。先按画面结构寻找近似源帧，再核对帧对和滑杆，最后重放每一个实际档位。报告以独占方式新建，重复运行请换输出文件名。下列参数对应 1440×3200、210 帧的单项录屏，源片为 638×1166。换片请重测裁切、坐标和时差。

```sh
python3 tools/whitening_sweep.py "$SOURCE" "$REFERENCE" "$OUT/pairs.csv" \
    --full "$OUT/100" --limit 425 --crop 192,370,1056,1894 \
    --transform 1.2106 -.495 -.10 --slider 90 1210 2540 --lag 2

# 核对 CSV 帧号与档位。匹配不可靠时先校正坐标和时间差，再生成配对表。
python3 tools/replay.py "$SOURCE" "$OUT/sweep" --source-pts --skin \
    --whiten-only 100 --whiten-steps "$OUT/pairs.csv"

python3 tools/whitening_sweep.py "$SOURCE" "$REFERENCE" "$OUT/actual.csv" \
    --steps "$OUT/sweep/steps" --limit 425 --crop 192,370,1056,1894 \
    --transform 1.2106 -.495 -.10 --slider 90 1210 2540 --lag 2
```

- `--limit` 限定从片头开始搜索的原片帧数，不可大于片长。`--crop` 指定录屏内视频区域。`--transform` 把半尺寸裁切画面的坐标乘以比例后加上 X、Y 偏移，得到原片像素坐标。以 128×224 灰度高通图的归一化相关度配对。重复画面、遮挡和切镜可能造成误配，应核查相关度低、帧号倒退或重复的记录。
- `--slider` 填写滑杆两端的水平坐标及中心行。工具读取白色滑块中心，`--lag` 填入实测的录屏画面滞后帧数。CSV 中 `slider` 是当帧控件位置，`level` 是校正后待渲染的档位。该值不进入安卓播放缓冲。
- 首轮 `--full` 由原片与满档结果线性估算，供筛查。第二轮 `--whiten-steps` 按 CSV 中从 0 开始的连续录屏帧号、源帧号与档位，在相同网格和分割输入上执行着色器。`--steps` 按录屏帧号读取实际结果。两轮须使用相同几何与时间校正参数。分析时另行排除无法确认的帧。
- `Y_MAE` 与 `RGB_MAE` 是每帧采样点的平均绝对误差。先对对齐画面做 9×9、σ 为 1.7 的高斯预滤波，再从 (4,4) 开始每 6 像素取样。亮度按 0.299 R + 0.587 G + 0.114 B 计算。录屏、PNG、CSV 和帧对只留本地。

### 固定档位与区域对照

先在本地核对抖音单项配置。将已复核的配对写入仓库外的 CSV，表头为 `reference_frame,source_frame,level`，依次是录屏帧号、原片帧号和美白档位。帧号从 0 开始，每个录屏帧只记录一次，避开拖动滑杆和转场。以下为本次竖版样本的取景示例，换片要重新测量。

```sh
python3 tools/compare_whitening.py "$SOURCE" "$REFERENCE" "$PAIRS" "$OUT" \
    --reference-crop 192,370,1056,1894 --source-crop 0,11,638,1144 \
    --region 802,160,184,310 --region 20,82,174,124 --region 584,1240,166,220 \
    --region 24,1440,86,86 --region 234,444,112,64 --region 454,708,68,42 \
    --region 506,996,96,48
```

矩形参数依次为左、上、宽、高。裁切框按各自视频像素填写，区域按裁切后的录屏坐标填写。工具仅在本机读取已选帧与 `$OUT/档位/六位原片帧号.png`，分别统计每个区域的亮度和通道均值差。它不会判定两端参数是否清空、帧号是否匹配或底层技术是否一致。[结果与限制](DEVELOPMENT.md#0260-美白单项验证)。

## 0.25.1 构建核对

- 版本号 48。沿用原签名、权限和模型，可直接覆盖 0.25.0。确认包内包含 `assets/glsl/SKIN_SUPPORT.frag` 和更新后的 `FINAL_FRAG.frag`。
- 运行 `./gradlew --max-workers=3 testDebugUnitTest assembleRelease`，关注 `FrameStageTest` 的推理顺序、中断、失败和片尾提交检查。桌面 GLES 环境另运行 `python3 tools/check_skin_edges.py`、`python3 tools/check_forehead.py` 和 `python3 tools/check_layer.py`。
- 用有低头和转脸镜头的本地视频，在实时和缓冲 1 秒之间切换。检查鼻翼、脸颊、下巴及发际线，在两种倍速下分别记录起播和再次等待时长。检查指定角色、双人、片尾、拖动进度、关闭美颜和导出。比较性能时采用同一台真机和同一片源。

## 0.25.0 构建核对

- 版本号 47，使用原证书覆盖 0.24.0。沿用包名、SDK、模型和权限。无需引入第三方媒体库。H.264 和 H.265 使用系统 MediaCodec。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease` 和 `sha256sum -c SHA256SUMS`。参见[导出回归记录](DEVELOPMENT.md#0250-分段导出与成片试看)。
- 用带时间码和声音的长片，选一段非关键帧开头的区间。检查试看、返回调整、取消和正式另存，核对输出首尾、旋转、音画同步及源文件。分别试 H.264、H.265 和双屏。播放缓冲设为 0 秒和 3 秒各试一次，检查导出退出后是否恢复原位置与播放状态。红米 K70 上另测 4K、长时间温升及可用空间不足。未支持的编码组合应给出提示。

## 0.24.0 构建核对

- 版本号 46，使用原证书覆盖 0.23.0。没有新增依赖、权限或模型。只在本地美颜缓冲模式额外需要同时运行源视频解码器、AVC 表面编码器和 AVC 播放解码器。
- 运行 `./gradlew --max-workers=3 testDebugUnitTest assembleRelease`。`RenderWindowTest` 覆盖时长设置、视频时间戳、缓冲耗尽、短片收尾、分割时间和双画面排布。验证签名和发布沿用第 4 节。
- 在安卓设备检查首页和播放器的「设置 → 播放缓冲」。选择 5 秒后打开本地 SDR 视频，检查进度、首次播放、暂停、拖至最后一帧、循环、变速、切换角色和编辑后重建。用含人脸的可变帧率视频检查双屏和长按的同帧关系。用短片和慢设备检查片尾与再次缓冲。另检查实时、网络、悬浮与导出路径。

## 0.23.0 构建核对

- 包名 `cn.lumina.player`，版本号 45，原签名覆盖 0.22.0。未新增权限、模型或角色库格式。APK 必须包含 `BUFFER_PACK.frag` 和 `BUFFER_UNPACK.frag`。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease` 与 `sha256sum -c SHA256SUMS`。按[开发指南](DEVELOPMENT.md#0230-截图与悬浮窗延迟)准备 Mesa 环境，运行 `python3 tools/check_delay.py`。可追加一段至少两秒的普通 SDR 定帧率视频路径检查一秒队列的纹理回读。
- 真机核对两个截图开关的默认状态。分别开启、关闭后重新打开角色页面或重启共享，在普通非受保护视频上测试截图。五种悬浮模式分别尝试 0、1000、2000 毫秒，检查调试读数、暂停末帧、旋转、切后台及恢复默认。长延迟时声音会提前。按第 4 节核对[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.23.0)附件。

## 0.22.0 构建核对

- 包名 `cn.lumina.player`，版本号 44。使用原签名覆盖 0.21.1，无需新权限或重新下载模型。角色库写入格式 9 后请勿降级。
- 运行 `./gradlew testDebugUnitTest assembleDebug assembleRelease` 和 `sha256sum -c SHA256SUMS`。试调复测可执行 `python3 tools/check_plans.py 本机视频.mp4 --refs 3 12 18 --center 12 --style TEXTURE`。准备条件和范围见[开发记录](DEVELOPMENT.md#0220-角色风格存档与稳定试调)。
- 覆盖安装后，在同一角色先保存「高级质感」试调建议，再选用另一种风格。重新打开后点回「高级质感」，核对 12 个值与锁定项。使用相同资料再次试调，并检查等待分割、取消和重试。按第 4 节核对[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.22.0)的标签、附件、签名及校验值。

## 0.21.1 构建核对

- 包名 `cn.lumina.player`，版本号 43。沿用原签名、模型、权限和编解码配置。可覆盖安装同签名 0.21.0。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`、`python3 tools/check_display.py` 和 `sha256sum -c SHA256SUMS`。参见[横版双屏铺满](DEVELOPMENT.md#0211-横版双屏铺满)的回归记录。
- 安装后选一段无内嵌黑边的横版视频，点一次对比。横竖持机分别检查上下半屏边缘及中缝，先单指拖动，再双指放大并还原。切到水平轴检查分界线，选择双屏导出并核对完整画幅。按第 4 节核对[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.21.1)的签名、附件和标签。

## 0.21.0 构建核对

- 包名 `cn.lumina.player`，版本号 42。沿用原签名、SDK、四种 ABI、依赖、模型与权限。支持覆盖安装同签名的 0.20.0。导出使用系统编解码器与文件选择器，无需额外安装 FFmpeg 或申请全盘写入权限。
- 运行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`、`python3 tools/check_display.py`、`python3 tools/verify_shaders.py` 和 `sha256sum -c SHA256SUMS`。对比测试范围见[开发记录](DEVELOPMENT.md#0210-双屏对比与本地视频导出)。
- 安装后选择横版和竖版 SDR 短片，核对三档循环、双屏同步缩放、白线位置、暂停及恢复。分别导出四种结果，比较原片文件哈希和效果视频的方向、时间戳、声画同步。检查取消、空间不足和拒绝覆盖已有文件。按第 4 节校验[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.21.0)及签名。

## 0.20.0 构建核对

- 包名 `cn.lumina.player`，版本号 41。沿用原签名、四种 ABI、依赖、模型和权限。覆盖安装后用旧角色试调，保存带锁定参数的方案并重启，核对数值和锁定状态。保存锁定项后旧版无法读取新格式，请勿降级。
- 运行 `./gradlew testDebugUnitTest assembleRelease`。离线测试按[高清回放记录](HD_STABILITY.md)区分人脸网格、侧脸肤质与原画。桌面回放脚本和 Java 通信格式要使用同一版本。
- 按第 4 节校验[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.20.0)的 APK、SHA-256、签名、版本与源码提交。真机重点核对快速转头、镜头移出和指定角色下的原画保护。

## 0.19.0 构建核对

- 包名 `cn.lumina.player`，版本号 40。三维脸型调整提前发布，版本名由 0.17.1 跳至 0.19.0。沿用原签名、ABI、模型和权限。没有角色库格式变更。
- 运行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`、`python3 -m unittest discover -s tools -p 'test_*.py'` 和 `sha256sum -c SHA256SUMS`。额外的 [HD 样片脚本](HD_STABILITY.md)使用桌面环境、curl 和 FFmpeg，素材及 ONNX Runtime 桌面 JAR 均保存在仓库外，构建 APK 无需它们。
- 按第 4 节核验[正式版](https://github.com/xhzren/SuYan/releases/tag/v0.19.0)的 APK、SHA-256、证书和对齐。真机覆盖安装后核对角色、方案及原有开关，分别用内置播放器和单应用共享复测同一段视频。

## 0.17.1 构建核对

- 包名 `cn.lumina.player`，版本号 39。沿用原签名、四种 ABI、SDK、模型和权限，支持覆盖安装 0.17.0。开启 AGP 的 BuildConfig 生成，「关于」自动显示应用版本名。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`、`python3 -m unittest discover -s tools -p 'test_*.py'` 和 `sha256sum -c SHA256SUMS`。查看[角色兼容性测试](DEVELOPMENT.md#0171-简化角色调节)。
- 覆盖安装时保留应用数据。核对角色详情只保留智能美颜方案的调参入口，原有身份照、配对和方案仍可用。按第 4 节核对[正式版附件](https://github.com/xhzren/SuYan/releases/tag/v0.17.1)。

## 0.17.0 构建核对

- 包名 `cn.lumina.player`，版本号 38。沿用原签名、四种 ABI、SDK、模型与依赖。没有新增权限或数据库迁移，可覆盖同签名 0.16.0。
- 运行 `./gradlew testDebugUnitTest assembleRelease`。离屏调参使用系统 EGL 和 OpenGL ES 3.0，无须单独安装优化器或下载模型。桌面测试的 Python 环境仅用于复核效果。
- 参照[自动调参](DEVELOPMENT.md#0170-渲染对比与自动调参)，核对照片回退、短片、取消、分屏及撤销。按第 4 节核对[正式版文件与校验值](https://github.com/xhzren/SuYan/releases/tag/v0.17.0)。

## 0.16.0 构建核对

- 包名 `cn.lumina.player`，版本号 37。沿用原发布证书、四种 ABI、SDK、模型和依赖。仅增加未导出的方案页，无新增系统权限。可覆盖安装同签名 0.15.1。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`、`sha256sum -c SHA256SUMS` 和 `python3 -m unittest discover -s tools -p 'test_*.py'`。按[智能美颜方案](DEVELOPMENT.md#0160-智能美颜方案)核对照片、短片、分屏、保存和恢复。
- 发布前确认没有提交临时探针、视频、人脸数据或明文签名材料。按第 4 节发布并核对[正式版附件](https://github.com/xhzren/SuYan/releases/tag/v0.16.0)。首次收藏或选用后写入角色库格式 7，可读旧格式 1–6，不建议降级或卸载。

## 0.15.1 构建核对

- 版本号 36，包名 `cn.lumina.player`，沿用原签名、SDK、ABI、依赖、模型和权限，可覆盖安装同签名 0.15.0。角色库和视频筛选记录格式不变。累计候选只保存在当前选片页的内存中。
- 执行 `sha256sum -c SHA256SUMS`、`./gradlew testDebugUnitTest assembleRelease` 和 `python3 -m unittest discover -s tools -p 'test_*.py'`。单独检查候选逻辑可运行 `./gradlew testDebugUnitTest --tests '*VideoDraftTest'`。
- 按[多段累计选片](DEVELOPMENT.md#0151-多段累计选片)验证新建和补图流程，再核对[正式版附件](https://github.com/xhzren/SuYan/releases/tag/v0.15.1)的证书与 SHA-256。

## 0.15.0 构建核对

- 包名 `cn.lumina.player`，版本号 35。沿用原签名、ABI、SDK、模型和依赖，不增加权限。可覆盖安装同签名 0.14.1。角色库兼容格式 1–5，首次保存带视频来源的身份照时写格式 6，旧版无法读取带新字段的档案。请勿卸载或降级。
- 执行 `sha256sum -c SHA256SUMS`、`./gradlew testDebugUnitTest assembleRelease` 和 `python3 -m unittest discover -s tools -p 'test_*.py'`。按[长视频选片回归](DEVELOPMENT.md#0150-长视频选片)对比两小时以上视频的全片和分段结果。测试视频放在仓库外，打包时无需样例。
- 覆盖安装后检查旧照片、目标照与配对。新建和补图均应支持定位、暂停、查看候选和取消。检查重复选片和清除记录，再核对[正式版附件](https://github.com/xhzren/SuYan/releases/tag/v0.15.0)的证书与 SHA-256。

## 0.14.1 构建核对

- 包名 `cn.lumina.player`，版本号 34，沿用发布证书、ABI、SDK、权限与角色库格式 5。支持覆盖同签名 0.14.0。新增资源 `app/src/main/assets/yunet.onnx` 和 `licenses/YuNet.txt` 已入库，使用现有的 ONNX Runtime Android 1.20.0，设备无需另行下载。
- 先用 `sha256sum -c SHA256SUMS` 检查模型及许可，再执行 `./gradlew testDebugUnitTest assembleRelease` 和 `python3 -m unittest discover -s tools -p 'test_*.py'`。按[桌面回放测试](README.md#桌面回放测试)准备依赖并运行 `python3 tools/check_forehead.py`、[远景回归和近景回归](DEVELOPMENT.md#0141-全身远景和额头)。发布后核对[正式版附件](https://github.com/xhzren/SuYan/releases/tag/v0.14.1)的证书与 SHA-256。
- 真机重点核对播放器和「高清稳定模式」。用横屏全身视频让人从画面边缘走向中间，检查蹲起、逆光和突然切到近景时的定位与强度。开关皮肤分割并切换通用与指定角色，对比额头、刘海、眉毛与肤色。另测无脸画面、拖动进度、双人交叉、暂停重绘及连续播放时的能耗。

## 0.14.0 构建核对

- 包名 `cn.lumina.player`，版本号 33，沿用原签名、依赖、模型、ABI 与角色库格式 5。可覆盖同签名 0.13.1。没有新增权限。
- 运行 `./gradlew testDebugUnitTest assembleRelease`，执行 [0.14.0 动态回放测试](DEVELOPMENT.md#0140-动态跟踪和肤质)，核对[正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.14.0)的安装包及摘要。
- 真机覆盖安装后，在播放器和「高清稳定模式」分别选择通用与指定角色，检查点头、侧转、手遮半脸、变焦、切镜和暂停重绘。核对「调试设置」的无网格比例、恢复时间、渲染提交和分析时差。关闭调试面板再观察长时间播放的流畅度与发热。

## 0.13.1 构建核对

- 版本号 32。沿用原包名、证书、ABI、SDK 和模型，不新增权限。安装包可覆盖同签名 0.13.0。角色库仍为格式 5，身份照、配对、目标照和智能开关无需迁移。
- 按第 4 节构建和签名。运行 `./gradlew testDebugUnitTest assembleRelease` 和 `python3 -m unittest tools.test_release`。安装[桌面依赖](README.md#桌面回放测试)后，使用同一提交的 Kotlin 类、MeshStream、VideoStream 和 Python 脚本进行[回归测试](DEVELOPMENT.md#0131-跟踪稳定性和角色参考)。
- 在[发布页](https://github.com/xhzren/SuYan/releases/tag/v0.13.1)核对签名包和摘要。安装后从视频导入横躺人脸，点候选头像查看整帧再取消。对照指定角色的目标照、配对和手动偏移，检查重启后设置保留。分别在播放器与高清稳定模式测试换人、双人同框和暂停重绘。在「调试设置 → 跟踪与表情」查看切镜数和首次跟踪时间。开启补帧时检查前后镜头交界处是否出现交叉变形。

## 0.13.0 构建核对

- 版本号 31。沿用现有 SDK、ABI、权限、模型和签名。角色库从格式 4 升到 5，兼容读取格式 1–4。首次保存修改后旧版应用无法读取新格式。请从[正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.13.0)下载并直接覆盖安装，不要卸载已有应用。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease` 和 `python3 -m unittest tools.test_release`。按[开发指南](DEVELOPMENT.md#0130-角色库视频选片和配对学习)的命令，可额外检查视频筛选和配对。Android 打包不需要下载测试视频或安装额外机器学习运行库。
- 安装后先检查旧角色选择、普通目标照和手动调节。分别从视频新建、补图、取消，再添加配对，重启并对比不同姿势。移除全部配对和普通目标照后，确认只给所选角色使用通用智能美颜。

## 0.12.1 构建核对

- 版本号 30。沿用原包名、签名证书、权限、模型、SDK 与 ABI，角色库格式保持为 4。通过[正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.12.1)获取 APK 和校验文件。
- 执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease` 和 `python3 -m unittest tools.test_release`。单独验证选框时可执行 `./gradlew testDebugUnitTest --tests '*RegionSelectionTest' --tests '*OverlayPlaybackTest'`。
- 直接覆盖安装后，在应用内框选、兼容框选中分别检查松手保留、拖边、双指缩放、确认与取消。播放器横竖屏分别点「采集」，检查新建角色输入时的底部按钮与已有角色切换。验证记录见[开发指南](DEVELOPMENT.md)。

## 0.12.0 构建核对

- 版本号 29，合并 0.11 的稳定性工作和 0.12 的皮肤处理。没有单独发 0.11 安装包。沿用包名、发布证书、SDK、ABI、权限与依赖。复用已有的 `selfie.tflite` 和 LiteRT。无需新模型、云服务或付费授权，原有模型的许可条件仍适用。
- 用 `sha256sum -c SHA256SUMS` 核验模型和证书，再执行 `./gradlew testDebugUnitTest assembleRelease` 及 `python3 -m unittest tools.test_release`。安装[桌面回放依赖](README.md#桌面回放测试)后，执行 `python3 tools/check_adaptive.py` 和 `python3 tools/replay.py sample.mp4 frames --preset 冻龄 --skin`。回放输出路径必须尚不存在。
- [正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.12.0)附签名 APK 和校验文件。直接覆盖 0.10.0 时保留现有角色库格式和旧智能开关。检查「美颜 → 智能」新增两个开关，再分别检查通用双人、指定角色、暂停切换、分屏原片侧、高清稳定模式与「皮肤分割」绿色调试图层。实测范围及限制见[开发指南](DEVELOPMENT.md)。

## 0.10.0 构建核对

- 版本号 27。包名、签名证书、SDK、ABI、权限与 Android 依赖不变。智能增强使用现有 GLES 3.0 管线。实验性超分权重已写入 `PRESENT.frag`，构建和播放都不需要下载模型。
- 在仓库根目录运行 `./gradlew testDebugUnitTest assembleRelease`，再运行 `python3 -m unittest tools.test_release`。桌面图像测试可按[回放说明](README.md#桌面回放测试)执行，新增 `python3 tools/check_adaptive.py`。可选的 `OPENBLAS_NUM_THREADS=1 python3 tools/train_detail.py` 用 NumPy 重做合成样本训练并打印权重，不自动改写源码。
- 通过[正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.10.0)下载签名包和校验文件。用原签名覆盖升级，避免卸载清空角色库。旧格式 1–3 可直接打开，首次修改会保存为格式 4，旧版应用不能读取新格式。发布前可在独立测试设备用非个人样本验证迁移。
- 安装后重点检查无角色播放、智能开关、暂停采集与取消、已有角色补图、专属调节、目标照移除和悬浮切换。验证范围和限制见[开发指南](DEVELOPMENT.md)。

## 0.9.4 构建核对

- 版本号 26，沿用原包名、证书、模型、权限与依赖。新增的角色详情 Activity 仅供应用内部使用。
- 请直接覆盖安装。角色库可读格式 1、2 和 3，保存选择或编辑角色后会写入格式 3，旧版本无法读取。预览图保存在本机私有目录，卸载会删除角色和预览。
- [正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.9.4)提供 APK 和校验文件。安装后分别验证框选预览和悬浮条的 ×，再检查悬浮选角、取消参考和角色详情。验证范围见[开发指南](DEVELOPMENT.md)。

## 0.9.3 构建核对

- 版本号 25。沿用原包名、证书、模型、权限和依赖。请覆盖安装，勿先卸载。新版可以读取旧角色库，新增或修改角色后写入格式 2，旧版无法读取新格式。
- 运行 `./gradlew testDebugUnitTest assembleRelease` 与 `python3 -m unittest tools.test_release`。照片及视频离线回放是可选开发检查，参见[开发指南](DEVELOPMENT.md)，正式 APK 不依赖 Python。
- [正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.9.3)提供 APK 和校验文件。升级后检查原角色选择，补充侧躺照并重启，确认角度分类和照片数量。切换「恢复全部」与指定角色，再检查转头和跳转播放。

## 0.9.2 构建核对

- 版本号 24。调试显示是用户可选功能，调试包和正式包均提供入口。两者首次使用均默认关闭。未新增模型、系统权限或 SDK 依赖。
- `./gradlew --offline --max-workers=3 testDebugUnitTest assembleDebug assembleRelease` 通过，117 项应用单测、5 项发布脚本测试及六组图形检查通过。新增 `python tools/check_debug.py`，环境准备和验证边界见[开发指南](DEVELOPMENT.md)。
- [正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.9.2)提供原签名 APK 和 SHA-256。安装后点右上角的滑杆图标，依次检查「常用」、单项开关、暂停显示、重新进入与清空。另检查内置视频、高清共享及小窗放大预览是否共用选择。

## 0.9.1 构建核对

- 版本号 23，沿用 0.9.0 的包名、签名、模型、权限和角色库格式。升级时直接覆盖安装，避免卸载后丢失已建角色。
- 使用本机依赖缓存运行 `./gradlew --offline --max-workers=3 testDebugUnitTest assembleRelease`。112 项单元测试、5 项发布脚本测试、资源摘要和五组图形检查通过。角色边缘的离线测试方法和局限见[开发指南](DEVELOPMENT.md)。
- [正式发布页](https://github.com/xhzren/SuYan/releases/tag/v0.9.1)提供 APK 和 SHA-256 校验文件。安装后可在同一段转头视频中切换指定角色与恢复全部，观察脸缘、遮挡和暂停后继续播放的表现。

## 0.9.0 构建核对

- 新增 Maven Central 依赖 `com.microsoft.onnxruntime:onnxruntime-android:1.20.0`。首次构建请联网，已有完整缓存后可执行 `./gradlew --offline --max-workers=3 testDebugUnitTest assembleDebug assembleRelease`。未新增系统权限，SDK 与 ABI 不变。
- `sha256sum -c SHA256SUMS` 检查新增的 `sface.onnx` 和 `selfie.tflite`。APK 内的人脸检测、识别和分割模型均与仓库原文件相同。109 项单测与五组图形检查通过，详见[开发指南](DEVELOPMENT.md)。
- 原证书签名的 APK 已核对包名 `cn.lumina.player`、版本名 `0.9.0`、版本号 `22`，通过 ZIP 完整性、16 KB ZIP 对齐和 v2、v3 签名验证。未在实体手机上覆盖安装。角色库数据与 Android Keystore 绑定，升级时请保持相同签名并直接覆盖，卸载会清除角色。
- [0.9.0 正式 APK](https://github.com/xhzren/SuYan/releases/download/v0.9.0/SuYan-0.9.0.apk) 的 SHA-256 为 `244c3083868a9b483f22af50e84e9d927cb124b46f84084b91b8c91b89c68304`。

## 0.8.7 构建核对

- 运行 `./gradlew --offline --max-workers=2 testDebugUnitTest assembleRelease`，99 项单元测试全部通过。离线构建需已缓存依赖。模型、SDK 和权限保持不变。
- 使用原证书签名，核验包名 `cn.lumina.player`、版本名 `0.8.7` 和版本号 `21`。ZIP 完整性、16 KB 对齐、v2 和 v3 签名检查通过，证书指纹与 0.8.6 一致。未进行真机安装。
- 本次签名 APK 的 SHA-256 为 `72c7055bf0678db80d4bdf47661eb10b40a081308d005f875d4624b3842ce28b`。

## 0.8.6 构建核对

- 运行 `./gradlew --offline --max-workers=2 testDebugUnitTest assembleRelease`，94 项单元测试通过。离线构建需要预先缓存依赖。包名、SDK、权限和签名证书不变。
- 发布版 `cn.lumina.player` 的 `versionName` 为 `0.8.6`，`versionCode` 为 `20`。已核对 ZIP 完整性、16 KB 对齐、v2 和 v3 签名，以及与 0.8.5 一致的证书指纹。未做真机覆盖安装。
- 本次签名 APK 的 SHA-256 为 `bc0ebfaef1f75729b1e9a200c2ffe8e5326b25ca975383509defd78e545197c4`。
- 桌面回放的裁切协议新增旋转、边界填充和侧脸展开参数。更新工程后请重新运行 `./gradlew compileDebugKotlin`，配套使用同一次提交中的 `tools/MeshStream.java` 和 `tools/replay.py`。详见[开发指南](DEVELOPMENT.md)。

## 0.8.5 构建核对

- 运行 `./gradlew --offline --max-workers=2 testDebugUnitTest assembleRelease`，83 项单元测试全部通过。离线模式需要事先缓存依赖。SDK、包名和权限保持不变。
- 发布包已通过 ZIP 完整性、16 KB 对齐与 v2、v3 签名检查，证书指纹同第 4.1 节。`aapt dump badging` 显示 `cn.lumina.player`、`versionName='0.8.5'` 和 `versionCode='19'`。未做真机覆盖安装。
- 本次签名 APK 的 SHA-256 为 `20377639cbdbca83df54d13a8ecab5eba68c09298112e8b148a7290c84fdb908`。该值仅用来核对此次交付文件。

## 0.8.1 覆盖安装包

> 以下为历史版本的构建记录。当前工程已设置版本号 20，请跳过此处的临时版本号脚本。

应用源码、测试、工具和构建配置已恢复到 [0.8.1 的提交](https://github.com/xhzren/SuYan/commit/ff9ba7614958d71d0a3868eec642283e23b75711)。直接构建的版本号为 14，Android 会阻止它覆盖安装在 0.8.2 至 0.8.4 上。需要覆盖安装时，在第 4.2 节使用以下命令。临时 Gradle 脚本仅为这次构建设置版本号 18，桌面名称、版本名、包名和签名密钥保持原样。

```bash
work=$(mktemp -d)
cat > "$work/install.gradle" <<'EOF'
gradle.beforeProject { p ->
    if (p.path == ':app') {
        p.pluginManager.withPlugin('com.android.application') {
            p.androidComponents.finalizeDsl { dsl ->
                dsl.defaultConfig.versionCode = 18
            }
        }
    }
}
EOF
./gradlew --init-script "$work/install.gradle" assembleRelease
```

随后直接按第 4.3 节签名，期间不要再运行默认的 `assembleRelease`。使用 `aapt dump badging` 核实包名为 `cn.lumina.player`、版本名为 `0.8.1`、版本号为 `18`。证书指纹应与第 4.1 节一致。

## 0.8.1 构建核对

包名 `cn.lumina.player`，版本名 0.8.1，版本号 14。沿用原签名、SDK 和权限。两个高清稳定模式入口都在同一 APK 中，构建和免 Root 入口均不需要 su。

1. 执行 `sha256sum -c SHA256SUMS` 和 `./gradlew testDebugUnitTest assembleDebug assembleRelease`。本次使用本地依赖缓存，76 项单元测试全部通过。
2. 按[桌面回放测试](README.md#桌面回放测试)检查着色器、采集、显示和妆容。保留脚本名 `tools/check_layer.py`，当前检查完整不透明画面及多种尺寸下的同帧原画。
3. 按第 4 节签名，核实版本及证书后可用 `adb install -r` 覆盖同签名旧版。本次正式包通过 v2、v3 签名验证、16 KB ZIP 对齐、压缩包完整性和着色器内容校验。真机验收见[开发指南](DEVELOPMENT.md#081-高清稳定模式)。

## 0.8.0 构建核对

版本名 0.8.0，版本号 13。无新增 SDK 或清单权限。免 Root 和 Root 线程调度使用同一 APK。构建机不需要 Root。只有在已具备 su 的手机上选择 Root 模式并同意后，应用才会请求该次调度操作。

运行 `./gradlew testDebugUnitTest assembleRelease`。在配置好的桌面测试环境执行 `python tools/check_layer.py` 和 `python tools/check_capture.py`。按第 4 节签名并核对证书，使用 `adb install -r` 覆盖旧版。Android 14 及以上系统须实际提供单应用共享。红米 K70 的验收步骤见[开发指南](DEVELOPMENT.md#080-原位美颜)。

## 0.7.1 构建核对

沿用下节的依赖、校验和构建命令，无新增权限或 SDK。按第 4 节签名后用 `aapt dump badging` 检查包名 `cn.lumina.player`、版本号 12 和版本名 0.7.1。覆盖安装前核对签名证书。验收时分别测试[应用内框选与兼容框选](README.md#看其他应用的视频)。应用内框选需要系统提供单应用共享，通常为 Android 14 QPR2 或更新版本。测试记录见[开发指南](DEVELOPMENT.md#071-框选和全屏)。

本次 66 项单元测试通过。已核对 0.7.1 的版本信息，证书指纹与 0.7.0 一致，v2、v3 签名验证、16 KB ZIP 对齐与 APK 完整性检查通过。

## 0.7.0 构建核对

继续使用 JDK 17、Platform 35 与 Build Tools 35.0.0。悬浮美颜使用系统 MediaProjection，无需新增 SDK、密钥或后端。

```sh
sha256sum -c SHA256SUMS
./gradlew testDebugUnitTest assembleRelease
# 选做，先按 README 配置 Linux Mesa 和 Python 测试环境
python tools/check_capture.py
python tools/check_display.py
python tools/check_youth.py
```

按第 4 节签名，核对 `aapt dump badging` 中的包名 `cn.lumina.player`、版本号 11、版本名 0.7.0 和发布证书指纹。安装后先测试原有本地播放，再按[悬浮美颜步骤](README.md#看其他应用的视频)使用另一个播放器测试。悬浮权限和每次屏幕共享授权都由设备系统管理，不需要写入构建配置。单应用共享需使用提供该选项的 Android 14 或更高版本。测试范围见[开发指南](DEVELOPMENT.md#070-悬浮美颜)。

本次 60 项单元测试通过，发布签名证书与 0.6.0 一致，APK 的 v2、v3 签名和 16 KB ZIP 对齐校验通过。

## 0.6.0 构建核对

在 Linux、JDK 17 和 SDK Platform 35 上执行以下命令，核对模型后同时生成调试包、测试报告和未签名发布包。

```sh
sha256sum -c SHA256SUMS
./gradlew --max-workers=4 testDebugUnitTest assembleDebug assembleRelease
```

本次 49 项单元测试均通过。按第 4 节用 Build Tools 35.0.0 对齐、签名并验证发布包，证书指纹与 0.5.0 一致，v2、v3 和 16 KB ZIP 对齐校验通过。可用以下命令核对安装包信息。应显示包名 `cn.lumina.player`、版本号 10 和版本名 0.6.0。

```sh
"$ANDROID_HOME/build-tools/35.0.0/aapt" dump badging app/build/outputs/apk/release/app-release.apk | head -1
```

仅签名后的 `app-release.apk` 可用于更新原正式版。ZIP 对齐检查不涵盖所有机型的原生库加载行为。已在 Android 9 x86 软件模拟器上从 0.5.0 覆盖升级到 0.6.0，启动后确认旧自定配方的「复古红 20」仍在。实体手机的兼容性、帧率与耗电仍需单独验证。

## 常见问题

| 现象 | 检查步骤 |
| --- | --- |
| `SDK location not found` | 核对 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir`，确认已安装 Platform 35 |
| Java 版本错误 | 检查 `./gradlew --version` 中的 JVM 和 IDE 的 Gradle JDK，切换后用 `./gradlew --stop` 停止旧守护进程 |
| 无法解析依赖 | 首次同步关闭离线模式，检查代理与依赖仓库连通性。缓存齐全后才使用 `--offline` |
| `Permission denied` | 通过 ZIP 解压到 Unix 系统后，必要时执行 `chmod +x gradlew` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 比对新旧 APK 的签名证书，换用同证书的构建或独立测试设备 |
| 能播放但没有处理效果 | 先选普通 SDR 正脸片段，关闭补帧，检查模型校验、分屏状态与 `adb logcat -s Lumina` |
