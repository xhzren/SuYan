# SuYan 项目交付约定

每次完成本项目的开发改动后，同步更新 [开发指南](DEVELOPMENT.md)，记录本次实现、验证结果和已知限制。使用方式或构建步骤有变化时，一并更新 README.md 或 BUILD.md。

将本次代码、测试和相关文档一起提交并推送到 [xhzren/SuYan](https://github.com/xhzren/SuYan)。遵循用户指定的分支，默认使用 main。先核对远端最新提交，保留他人改动，不强制覆盖。推送后核实远端提交，并在交付时提供链接。若推送受阻，说明原因和未同步的内容。

## 正式版交付

完成应用开发后，默认用原签名构建并发布到 [GitHub Releases](https://github.com/xhzren/SuYan/releases)，无需再询问是否发布。仅更新文档或发布工具时保留现有应用版本和已发布的安装包。

1. 递增 `versionCode`，设置新的 `versionName`，同步更新测试、README.md、DEVELOPMENT.md 和 BUILD.md。运行相关回归测试及 `./gradlew testDebugUnitTest assembleRelease`。
2. 提交前检查文件清单。签名相关文件仅提交加密备份和公开证书。禁止提交恢复码、明文密钥库、口令、APK、用户视频、截图或人脸数据。按上文推送源码并核对 `main`。
3. 使用已授权的仓库外恢复码文件，通过环境变量 `LUMINA_RECOVERY_FILE` 传入路径，或使用已配置的原密钥库及口令文件。不打印密钥内容，不把恢复码写入仓库或工作流。缺失时保留现有发布签名，不创建替代密钥。
4. 推送后在干净的 `main` 执行 `python3 tools/release.py --publish --notes /path/to/release-notes.md`，发布说明使用面向用户的中文，可在仓库外准备。脚本重新测试、打包、签名，校验版本和源码提交，将正式 APK 和校验文件单独推送到 `apk` 分支，再创建对应版本的 Release。GitHub Actions 负责核验和附加文件。
5. 核对 Release 标签、附件大小及 SHA-256，交付 GitHub 正式 APK 直链、发布页和源码链接。若附件上传未完成，按 [BUILD.md](BUILD.md) 重试附件工作流。保留原标签，不覆盖已有版本。
