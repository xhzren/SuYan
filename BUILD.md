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

```sh
./gradlew assembleRelease
```

默认输出 `app/build/outputs/apk/release/app-release-unsigned.apk`。安装前需使用自己的密钥签名。Android Studio 可从 **Build → Generate Signed Bundle / APK → APK** 进入向导。首次发行时创建并妥善备份密钥，后续更新继续使用同一证书并递增 [app/build.gradle](app/build.gradle) 中的 `versionCode`。

已持有密钥时，可在 Bash 中将 `KEYSTORE` 设为仓库外的密钥库绝对路径，将 `KEY_ALIAS` 设为别名。以下命令在项目根目录执行，由签名工具交互式读取口令。

```sh
set -e
BT="$ANDROID_HOME/build-tools/35.0.0"
OUT=app/build/outputs/apk/release
"$BT/zipalign" -f -P 16 4 "$OUT/app-release-unsigned.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --out "$OUT/app-release.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$OUT/app-release.apk"
"$BT/zipalign" -c -P 16 4 "$OUT/app-release.apk"
```

最终文件为 `app/build/outputs/apk/release/app-release.apk`。仓库不含历史发布密钥、口令或签名配置。新建密钥签出的包不能覆盖原证书签名的版本。分发前请阅读[权重许可](app/src/main/assets/licenses/Framegen-weights.txt)，即使关闭补帧功能，APK 仍包含受限权重。

## 常见问题

| 现象 | 检查步骤 |
| --- | --- |
| `SDK location not found` | 核对 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir`，确认已安装 Platform 35 |
| Java 版本错误 | 检查 `./gradlew --version` 中的 JVM 和 IDE 的 Gradle JDK，切换后用 `./gradlew --stop` 停止旧守护进程 |
| 无法解析依赖 | 首次同步关闭离线模式，检查代理与依赖仓库连通性。缓存齐全后才使用 `--offline` |
| `Permission denied` | 通过 ZIP 解压到 Unix 系统后，必要时执行 `chmod +x gradlew` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 比对新旧 APK 的签名证书，换用同证书的构建或独立测试设备 |
| 能播放但没有处理效果 | 先选普通 SDR 正脸片段，关闭补帧，检查模型校验、分屏状态与 `adb logcat -s Lumina` |
