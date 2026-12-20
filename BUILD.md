# 构建和安装映柔 0.8.4

[项目首页](README.md) · [开发指南](DEVELOPMENT.md)

仓库名称为 SuYan，Android Studio 工程名为 Lumina，手机桌面名称为映柔。唯一的应用模块为 `:app`，包名为 `cn.lumina.player`，版本名为 `0.8.4`，版本号为 `17`。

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

首次运行 Wrapper 会从 Gradle 下载发行包，依赖从 Google Maven 和 Maven Central 解析。Gradle 发行包校验值已写入 [Wrapper 配置](gradle/wrapper/gradle-wrapper.properties)。人脸模型、补帧权重和计算图已随仓库提供，无需另行下载模型、申请 SDK 密钥或安装 Python。可在 Linux 上执行 `sha256sum -c SHA256SUMS`，在 macOS 上执行 `shasum -a 256 -c SHA256SUMS`，核对 Wrapper JAR 和模型文件。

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

安装后打开一段本地 SDR 视频，选择「高级」。右上角出现「✦ 高级」代表存在可用的人脸轨迹。参照[三套风格参数](STYLES.md)核对高级的美拉德眼妆 45、童真的美白 70 和经典的嘴巴宽度 −5。在美颜底栏依次选择冰透、元气橘、冻伤和水光。调低口红强度，切到「无」后选回元气橘并重启，确认四项读数保留。左右滑动底栏检查其余分类。点回转箭头应恢复高级和美拉德眼妆 45。窄屏可左右滑动风格栏，检查其余四种预设。开启分屏、拖动白线、双指放大、单指平移，再点左侧还原。完整检查步骤见[开发指南](DEVELOPMENT.md)。

## 4. 构建和签名正式版

### 4.1 发布配置

要让已安装的映柔继续接收覆盖更新，保留包名 `cn.lumina.player`，使用原签名密钥，并在 [app/build.gradle](app/build.gradle) 中递增 `versionCode`。0.8.4 的版本号是 17，后续发布使用更高的版本号。

| 配置项 | 0.4.0 至 0.8.4 的发布配置 |
| --- | --- |
| 密钥库文件 | `personal.p12`，类型为 `PKCS12` |
| 密钥别名（Key alias） | `lumina` |
| 密钥类型 | RSA 3072 位 |
| APK 签名方案 | v2、v3 |
| 签名证书 SHA-256 | `497b7716ec0ee11ddbd02e8a3f20d1866464b1c55d34b29995b8520734375e02` |

### 换环境恢复签名

仓库中的[签名备份](signing/lumina-signing.tar.asc)包含原密钥库 `personal.p12` 和签名口令文件 `key.pass`，整个归档由 GnuPG 加密。**恢复码文件 `SuYan-recovery.txt` 由密钥持有人单独保管**。拿到恢复码的人可以使用这份公开备份签发应用更新，请把它保存在密码管理器或受控的离线存储中。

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

## 0.8.4 构建核对

包名 `cn.lumina.player`，版本名 0.8.4，版本号 17。SDK、模型、ABI 及权限未变。免 Root 与可选 Root 线程调度使用相同的处理逻辑。

1. 执行 `sha256sum -c SHA256SUMS` 和 `./gradlew --offline --max-workers=3 testDebugUnitTest assembleDebug assembleRelease`，95 项测试全部通过。首次下载依赖请省略 `--offline`。
2. 按[桌面回放测试](README.md#桌面回放测试)检查着色器和画面。可用 `python tools/replay.py sample.mp4 lag --shared --captions --preset 高级 --sample-ms 95 --lag-ms 31 --track-only` 复查稀疏检测和迟到结果。输出目录须为新目录。[回放结果与限制](DEVELOPMENT.md#084-移动与侧脸稳定性)。
3. 按第 4 节使用原密钥签名。已核实证书与 0.8.3 相同，支持覆盖安装。v2、v3 签名、16 KB ZIP 对齐、压缩包完整性和包内 13 个着色器内容校验通过。本次签名 APK 的 SHA-256 为 `cc4b5da355f32690be19e22aa3e30aa4b5d11af2ab2beb8f89610b989d6d697f`。

## 0.8.3 构建核对

包名 `cn.lumina.player`，版本名 0.8.3，版本号 16。沿用 0.8.2 的 SDK、模型和权限。高清稳定模式默认关闭字幕保护，无需迁移设置。

1. 执行 `sha256sum -c SHA256SUMS` 和 `./gradlew --offline --max-workers=3 testDebugUnitTest assembleDebug assembleRelease`。使用本机已缓存的依赖，87 项测试通过，调试包和发布包均构建成功。首次下载依赖请省略 `--offline`。
2. 完成[桌面回放测试](README.md#桌面回放测试)中的着色器和采集、显示、妆容、字幕检查。用 `--shared` 回放默认路径，另加 `--captions` 测试可选保护。对比方法见[开发指南](DEVELOPMENT.md#083-恢复高清稳定模式的人脸稳定性)。
3. 按第 4 节签名，核实发布证书与 0.8.1、0.8.2 均相同，支持覆盖安装。v2、v3、16 KB ZIP 对齐、压缩包完整性以及 APK 内 13 个着色器文件的内容校验均通过。本次签名 APK 的 SHA-256 为 `8e91e3105d405cddced719d9e1a41a06201310613d95535369011924bd25f5e9`。

## 0.8.2 构建核对

包名 `cn.lumina.player`，版本名 0.8.2，版本号 15。沿用 0.8.1 的 SDK、模型和清单权限。两个高清稳定模式入口默认启用字幕与图标保护，无需额外模型文件。

1. 执行 `sha256sum -c SHA256SUMS` 和 `./gradlew testDebugUnitTest assembleDebug assembleRelease`。本次使用离线缓存，86 项单元测试全部通过。
2. 在[桌面回放环境](README.md#桌面回放测试)中执行 `python tools/check_guard.py`。该脚本依赖上一步生成的 Kotlin 调试类，覆盖移动文字、按钮、进度条、未遮挡脸颊和保护解除。用 `python tools/replay.py sample.mp4 result --preset 冻龄 --shared --sample-ms 65` 复查实拍片段，输出目录须为新目录。
3. 按第 4 节签名。已核实发布证书与 0.8.1 一致，v2、v3、16 KB ZIP 对齐及压缩包完整性校验通过，包内 13 个着色器文件与工程一致。可覆盖同签名旧版。详细结果与限制见[开发指南](DEVELOPMENT.md#082-字幕与图标保护)。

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
