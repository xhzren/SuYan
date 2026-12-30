# TinyASR 到 SubRip 的命令行程序

[main.rs](main.rs) 从标准输入逐秒读取 16 kHz 单声道有符号 16 位小端 PCM，在标准输出写入 UTF-8 SubRip。参数依次为语言模型路径、语音检测模型路径和语言代码。输入结束时处理最后不足一秒的样本。按停顿、句末标点、约 6 秒或 42 字符分段，段落以完整词为单位。时间戳来自识别结果，复核字幕时请留意句首和句尾。

## 源码与许可

- [tinyasr-source.tar.gz](tinyasr-source.tar.gz) 包含 [dkaraush/tinyasr 的固定版本](https://github.com/dkaraush/tinyasr/tree/8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0) 中未经修改的 `src/`、Cargo 清单、锁文件和许可。使用标准库特性和上游默认束宽。仓库根目录的 [SHA256SUMS](../../SHA256SUMS) 标识源码包、检测模型和四个 Android 产物。
- 本目录的程序和脚本按 [GPL-3.0-or-later](../src/main/assets/tinyasr/LICENSE) 提供。TinyASR 引擎及语言模型的[上游额外许可](../src/main/assets/tinyasr/LICENSE-EXCEPTION.md)随附。Silero VAD 及 Rust 声明见 [TinyASR.txt](../src/main/assets/licenses/TinyASR.txt)。
- Android 直接启动这个可单独运行的程序，通过标准输入输出交换 PCM 和 SRT。文件名采用 `libtinyasr_srt.so` 便于系统安装到只读原生库目录。它是 PIE 可执行文件，没有 JNI 入口。APK 不含三种语言模型，运行时只接受下方固定版本的模型数据。

## 从源码构建

在项目根目录操作。脚本用 rustc 直接编译，不需要联网解析 Cargo 依赖。此版使用 Linux x86_64、Rust 1.101.0、Android NDK r27d，目标 API 26。armeabi-v7a 需要 NEON。

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
export ANDROID_NDK_HOME=/absolute/path/to/android-ndk-r27d
bash speech/cli/build.sh
```

仅重建 arm64 时运行 `bash speech/cli/build.sh arm64-v8a`。输出位置为 `speech/src/main/jniLibs/<ABI>/libtinyasr_srt.so`。构建参数设置了 16 KiB 加载段对齐。可执行 `readelf -lW` 核对 LOAD 段，使用 `readelf -dW` 检查依赖。常规 Android 打包直接使用仓库中的产物。

## 桌面验证

下载[对应语言模型](../../README.md#tinyasr-语音转写)。下例假定工作目录中有中文模型压缩文件和带语音的 `video.mp4`，需安装 FFmpeg。构建桌面版无需 Android SDK。

```sh
bash speech/cli/build.sh --host "$PWD/tinyasr-srt"
cp speech/src/main/assets/tinyasr/silero_vad.onnx .
gzip -dc zh.tzf.gz > zh.tzf
sha256sum zh.tzf silero_vad.onnx
ffmpeg -v error -i video.mp4 -map 0:a:0 -ac 1 -ar 16000 -f s16le - | \
  ./tinyasr-srt zh.tzf silero_vad.onnx zh-Hans > output.srt
```

校验解压后的文件。手机端使用相同的[大小和摘要](../src/main/java/cn/lumina/speech/Models.kt)。

| 参数 | 文件 | 字节 | SHA-256 |
| --- | --- | ---: | --- |
| zh-Hans | zh.tzf | 49852403 | `77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd` |
| en | en-ru-uk.tzf | 38257705 | `78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69` |
| ja | ja.tzf | 43302166 | `a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8` |
| 共用 | silero_vad.onnx | 2204103 | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |
