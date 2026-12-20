# 构建和安装映柔 0.4.1

[项目首页](README.md) · [开发指南](DEVELOPMENT.md)

仓库名称为 SuYan，Android Studio 工程名为 Lumina，手机桌面名称为映柔。唯一的应用模块为 `:app`，包名为 `cn.lumina.player`，版本名为 `0.4.1`，版本号为 `6`。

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

安装后打开一段本地 SDR 视频，选择「高级」。右上角出现「✦ 高级」代表存在可用的人脸轨迹。切换到「冻龄」，核对总强度 100、磨皮 90、嘴巴宽度 −20、西柚色 50。再切换到「原生」，核对额头 −25、豆沙粉 50。开启分屏、拖动白线、双指放大、单指平移，再点左侧还原。检查暂停、长按对照、循环和横竖屏切换。完整检查步骤见[开发指南](DEVELOPMENT.md)。

## 4. 构建和签名正式版

### 4.1 换账号或电脑前先备份

要让已安装的映柔继续接收覆盖更新，保留包名 `cn.lumina.player`，使用原签名密钥，并在 [app/build.gradle](app/build.gradle) 中递增 `versionCode`。0.4.1 的版本号是 6，后续发布使用更高的版本号。

| 配置项 | 0.4.0 和 0.4.1 的发布配置 |
| --- | --- |
| 密钥库文件 | `personal.p12`，类型为 `PKCS12` |
| 密钥别名（Key alias） | `lumina` |
| 密钥类型 | RSA 3072 位 |
| APK 签名方案 | v2、v3 |
| 签名证书 SHA-256 | `497b7716ec0ee11ddbd02e8a3f20d1866464b1c55d34b29995b8520734375e02` |

1. **离开原环境前**，把 `personal.p12` 加密备份到自己控制的位置，将口令另存到密码管理器。原构建环境的 `.lumina-signing` 目录与项目目录同级，`key.pass` 是明文口令文件。请勿将它和密钥库一起打包、上传 GitHub 或粘贴到聊天中。
2. **在新环境**，把密钥库恢复到仓库外，例如 `$HOME/.lumina-signing/personal.p12`。在 Linux 或 macOS 上，将目录权限设为 `700`，文件权限设为 `600`。签名时可直接输入口令，无需把明文口令文件复制到新环境。
3. **核对签名**。第 4.3 节的命令在签名前核对密钥库证书，签名后再核对 APK 证书。表中指纹对应签名证书，APK 文件的 SHA-256 会随版本变化。确认新环境能签名并通过核验后，再停用原环境。

GitHub 只保存配置说明。仅凭仓库、别名、证书指纹或旧 APK 无法恢复私钥。缺少密钥时仍可按第 3 节构建调试版。不要为了测试而卸载已有正式版，也不要用同名新密钥替代旧密钥。

### 4.2 构建未签名 APK

在项目根目录运行以下命令。Gradle 默认生成 `app/build/outputs/apk/release/app-release-unsigned.apk`，不会自动读取签名文件。

```sh
./gradlew assembleRelease
```

用 Android Studio 签名时，进入 **Build → Generate Signed Bundle / APK → APK**。在 **Key store path** 选择已有的 `personal.p12`，**Key alias** 填 `lumina`，在密码栏输入原口令，选择 `release`。使用命令行时按下一节操作。

### 4.3 命令行签名和校验

在项目根目录使用 Bash。示例默认从终端读取口令。若密钥库保存在其他位置，提前设置 `LUMINA_KEYSTORE` 为密钥库的绝对路径。若由可信的构建环境提供口令文件，可把 `LUMINA_PASS_FILE` 设为该文件的绝对路径，只需一行原口令。本项目的密钥库和私钥共用该口令，签名时只指定一次 `--ks-pass`。两个变量都只填写路径。例如在原构建环境中，可先在项目根目录运行以下两行。新环境按实际存放位置调整，交互输入口令时跳过第二行。

```sh
export LUMINA_KEYSTORE="$(dirname "$PWD")/.lumina-signing/personal.p12"
export LUMINA_PASS_FILE="$(dirname "$PWD")/.lumina-signing/key.pass"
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

## 常见问题

| 现象 | 检查步骤 |
| --- | --- |
| `SDK location not found` | 核对 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir`，确认已安装 Platform 35 |
| Java 版本错误 | 检查 `./gradlew --version` 中的 JVM 和 IDE 的 Gradle JDK，切换后用 `./gradlew --stop` 停止旧守护进程 |
| 无法解析依赖 | 首次同步关闭离线模式，检查代理与依赖仓库连通性。缓存齐全后才使用 `--offline` |
| `Permission denied` | 通过 ZIP 解压到 Unix 系统后，必要时执行 `chmod +x gradlew` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 比对新旧 APK 的签名证书，换用同证书的构建或独立测试设备 |
| 能播放但没有处理效果 | 先选普通 SDR 正脸片段，关闭补帧，检查模型校验、分屏状态与 `adb logcat -s Lumina` |
