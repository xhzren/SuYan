#!/usr/bin/env python3
"""Build and verify locally. Only --publish may write to GitHub."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import ssl
import subprocess as sp
import tarfile
import tempfile
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REPO = "xhzren/SuYan"
PACKAGE = "cn.lumina.player"
FINGERPRINT = "497b7716ec0ee11ddbd02e8a3f20d1866464b1c55d34b29995b8520734375e02"
BACKUP = ROOT / "signing/lumina-signing.tar.asc"
OUTPUT = ROOT / "app/build/outputs/apk/release"


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def output(*args, **kwargs):
    return sp.check_output(args, **kwargs).decode().strip()


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def restore(folder):
    # Never pass private data as a command argument or extract paths from the tar.
    if os.getenv("LUMINA_KEYSTORE"):
        require(os.getenv("LUMINA_PASS_FILE"), "需要指定 LUMINA_PASS_FILE")
        return Path(os.environ["LUMINA_KEYSTORE"]), Path(os.environ["LUMINA_PASS_FILE"])
    recovery = Path(os.getenv("LUMINA_RECOVERY_FILE", Path.home() / "SuYan-recovery.txt"))
    require(recovery.is_file(), "请在仓库外提供 LUMINA_RECOVERY_FILE 或配置密钥库和口令文件")
    archive = sp.check_output([
        "gpg", "--homedir", folder, "--batch", "--no-symkey-cache",
        "--pinentry-mode", "loopback", "--passphrase-file", recovery, "--decrypt", BACKUP
    ])
    key, password = folder / "personal.p12", folder / "key.pass"
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:") as tar:
        for path in (key, password):
            entry = tar.getmember(path.name)
            require(entry.isfile(), "签名归档格式不正确")
            path.write_bytes(tar.extractfile(entry).read())
    return key, password


def verify_speech_files(apk):
    # Check the packaged paths and bytes actually used at runtime, after Android asset processing.
    source = ROOT / "speech/src/main"
    assets = ["tinyasr/silero_vad.onnx", "tinyasr/LICENSE", "tinyasr/LICENSE-EXCEPTION.md",
              "licenses/TinyASR.txt"]
    files = {f"assets/{name}": source / "assets" / name for name in assets}
    for abi in ("arm64-v8a", "armeabi-v7a", "x86", "x86_64"):
        path = f"{abi}/libtinyasr_srt.so"
        files[f"lib/{path}"] = source / "jniLibs" / path
    for name, path in files.items():
        require(name in apk.namelist() and apk.read(name) == path.read_bytes(),
                f"TinyASR 资源缺失或内容不符，检查 {name}")


def verify_translation_files(apk):
    source = ROOT / "app/src/main"
    files = {"assets/licenses/llama.cpp.txt": source / "assets/licenses/llama.cpp.txt"}
    for doc in ("Notice", "License"):
        path = f"assets/licenses/hy-mt/{doc}.txt"
        files[path] = source / path
    for name in ("libggml.so", "libggml-base.so", "libggml-cpu-android_armv8.0_1.so",
                 "libggml-cpu-android_armv8.2_1.so", "libllama.so", "libsubtitle_mt.so"):
        files[f"lib/arm64-v8a/{name}"] = source / "jniLibs/arm64-v8a" / name
    for name, path in files.items():
        require(name in apk.namelist() and apk.read(name) == path.read_bytes(), f"翻译引擎文件缺失或不符 {name}")
    require(not any(n.lower().endswith(".gguf") for n in apk.namelist()), "禁止内嵌翻译模型")


def build(offline, commit=None):
    bt = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    sp.run(["sha256sum", "-c", "SHA256SUMS"], check=True)
    public = ssl.PEM_cert_to_DER_cert(Path("signing/lumina-release.crt").read_text())
    require(hashlib.sha256(public).hexdigest() == FINGERPRINT, "发布证书指纹不符")
    gradle = ["./gradlew", "--max-workers=3", "testDebugUnitTest", "assembleRelease"]
    sp.run(gradle + (["--offline"] if offline else []), check=True)
    metadata = json.loads((OUTPUT / "output-metadata.json").read_text())
    item, = metadata["elements"]
    version, code = item["versionName"], item["versionCode"]
    require(metadata["applicationId"] == PACKAGE and metadata["variantName"] == "release"
            and re.fullmatch(r"\d+\.\d+\.\d+", version), "请检查包名和正式版本号")
    apk = OUTPUT / f"SuYan-{version}.apk"
    with tempfile.TemporaryDirectory() as temp:
        folder = Path(temp)
        aligned = folder / "aligned.apk"
        sp.run([bt / "zipalign", "-f", "-P", "16", "4", OUTPUT / "app-release-unsigned.apk", aligned], check=True)
        key, password = restore(folder)
        cert = sp.check_output(["keytool", "-exportcert", "-storetype", "PKCS12", "-keystore",
                                key, "-alias", "lumina", "-storepass:file", password])
        require(cert == public, "密钥库与原签名证书不匹配")
        sp.run([bt / "apksigner", "sign", "--ks", key, "--ks-type", "PKCS12", "--ks-key-alias", "lumina",
                "--ks-pass", f"file:{password}", "--v4-signing-enabled", "false", "--out", apk, aligned], check=True)
    report = output(bt / "apksigner", "verify", "--verbose", "--print-certs", apk)
    require(f"certificate SHA-256 digest: {FINGERPRINT}" in report and "Number of signers: 1" in report
            and all(re.search(rf"Verified using v{i} scheme .*: true", report) for i in (2, 3)), "签名校验失败")
    sp.run([bt / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    package = output(bt / "aapt", "dump", "badging", apk).splitlines()[0]
    require(f"name='{PACKAGE}' versionCode='{code}' versionName='{version}'" in package, "APK 版本或包名不符")
    with zipfile.ZipFile(apk) as z:
        require(z.testzip() is None, "APK ZIP 校验失败")
        verify_speech_files(z)
        verify_translation_files(z)
        if commit:
            info = z.read("META-INF/version-control-info.textproto").decode()
            require(f'revision: "{commit}"' in info, "APK 内记录的源码提交与 main 不符，请重新构建")
        require(not any(n.lower().endswith((".p12", ".pass", ".keystore", ".jks", "roles.dat", "recovery.txt"))
                        for n in z.namelist()), "APK 含有不应发布的文件")
    checksum = apk.with_suffix(".apk.sha256")
    checksum.write_text(f"{digest(apk)}  {apk.name}\n")
    print(package, apk, checksum.read_text(), sep="\n")
    return version, code, apk, checksum


def check_source(commit):
    require(not output("git", "status", "--porcelain"), "发布前请提交所有修改")
    remote = output("git", "remote", "get-url", "--push", "origin").removesuffix(".git")
    require(remote in (f"https://github.com/{REPO}", f"git@github.com:{REPO}", f"ssh://git@github.com/{REPO}"),
            "请核对 origin 的推送地址")
    require(output("git", "branch", "--show-current") == "main" and output("git", "rev-parse", "HEAD") == commit
            and output("gh", "api", f"repos/{REPO}/commits/main", "--jq", ".sha") == commit
            and output("git", "ls-remote", "origin", "refs/heads/main").split()[0] == commit,
            "本地 main 与 GitHub main 不一致")


def publish_files(files, commit):
    # A distribution branch keeps binary history out of main. Build its tree
    # from the two allowlisted blobs, without switching branches or staging files.
    sp.run(["git", "fetch", "--no-tags", "origin", "refs/heads/apk"], check=True)
    previous = output("git", "rev-parse", "FETCH_HEAD")
    entries = ""
    for path in files:
        require(path.stat().st_size < 100 * 1024**2, "文件达到 GitHub 普通 Git 文件大小上限，请改用 Release 附件")
        blob = output("git", "hash-object", "-w", "--", path)
        entries += f"100644 blob {blob}\t{path.name}\n"
    tree = output("git", "mktree", input=entries.encode())
    revision = previous
    if output("git", "rev-parse", previous + "^{tree}") != tree:
        revision = output("git", "commit-tree", tree, "-p", previous, "-m",
                          f"发布 {files[0].name}", "-m", f"Source: {commit}")
        sp.run(["git", "push", "origin", f"{revision}:refs/heads/apk"], check=True)
    base = f"https://raw.githubusercontent.com/{REPO}/{revision}"
    for path in files:
        with tempfile.TemporaryDirectory() as tmp:
            copy = Path(tmp) / path.name
            sp.run(["curl", "--proto", "=https", "--proto-redir", "=https", "-fsSL", "--retry", "4",
                    "--retry-all-errors", "--max-time", "180", f"{base}/{path.name}", "-o", copy], check=True)
            require(digest(copy) == digest(path), "从 GitHub 回读的文件校验不一致")
    return base


def confirm_assets(tag, files, timeout=240):
    expected = {p.name: ("sha256:" + digest(p), p.stat().st_size) for p in files}
    deadline = time.monotonic() + timeout
    while True:
        release = json.loads(output("gh", "api", f"repos/{REPO}/releases/tags/{tag}"))
        uploaded = {a["name"]: a for a in release["assets"] if a["state"] == "uploaded"}
        for name in expected.keys() & uploaded.keys():
            asset = uploaded[name]
            require((asset["digest"], asset["size"]) == expected[name], f"GitHub 附件内容不一致，停止发布核验 {name}")
        if expected.keys() <= uploaded.keys():
            return release
        require(time.monotonic() < deadline, "Release 已创建，附件未齐。请查看 attach-apk 工作流，不要重复发布同一版本")
        time.sleep(8)


def publish(commit, version, code, apk, checksum, notes):
    check_source(commit)
    tag = "v" + version
    require(not output("git", "ls-remote", "origin", f"refs/tags/{tag}"), "该版本已发布或已有同名标签，请勿覆盖")
    latest = output("gh", "api", f"repos/{REPO}/releases/latest", "--jq", ".tag_name")
    require(re.fullmatch(r"v\d+\.\d+\.\d+", latest), "请检查最近的正式版本标签")
    sp.run(["git", "fetch", "--no-tags", "origin", f"refs/tags/{latest}"], check=True)
    old = output("git", "show", "FETCH_HEAD:app/build.gradle")
    old_code = int(re.search(r"(?m)^\s*versionCode\s+(\d+)", old)[1])
    require(code > old_code, f"versionCode 必须大于上次发布的 {old_code}")
    base = publish_files([apk, checksum], commit)
    check_source(commit)
    body = (f"**[下载映柔 {version} 正式版 APK]({base}/{apk.name})** · "
            f"[SHA-256 校验文件]({base}/{checksum.name})\n\n{notes}\n\n"
            f"适用于 Android 8.0 及以上，可覆盖同签名旧版。Framegen 补帧权重仅限个人使用和非商业研究。"
            f"详见[权重许可](https://github.com/{REPO}/blob/{tag}/app/src/main/assets/licenses/Framegen-weights.txt)。\n\n"
            f"APK SHA-256 为 `{digest(apk)}`。\n")
    sp.run(["gh", "release", "create", tag, "-R", REPO, "--target", commit, "--latest",
            "--title", f"映柔 {version}", "--notes-file", "-"], input=body.encode(), check=True)
    release = confirm_assets(tag, [apk, checksum])
    require(not release["draft"] and not release["prerelease"] and base in release["body"]
            and output("git", "ls-remote", "origin", f"refs/tags/{tag}").split()[0] == commit,
            "发布状态或标签不一致，请检查 Release")
    print(release["html_url"], f"https://github.com/{REPO}/releases/download/{tag}/{apk.name}", sep="\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="Use the local Gradle dependency cache")
    parser.add_argument("--publish", action="store_true", help="Publish the pushed main commit as a GitHub release")
    parser.add_argument("--notes", type=Path, help="Public release notes in Markdown")
    args = parser.parse_args()
    os.umask(0o077)
    notes = args.notes.read_text().strip() if args.notes else None
    os.chdir(ROOT)
    head = None
    if args.publish:
        head = output("git", "rev-parse", "HEAD")
        check_source(head)
    result = build(args.offline, head)
    if args.publish:
        publish(head, *result, notes or output("git", "log", "-1", "--format=%s"))
