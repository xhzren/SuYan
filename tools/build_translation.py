"""Rebuild the Android arm64 subtitle worker using Linux x86_64 and Android NDK r29."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tarfile
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1]
REV = "7d9b57b782f3a37bbbae382aa725c459ff0b5705"
ASSET = "https://github.com/ggml-org/llama.cpp/releases/download/b13866/llama-b13866-bin-android-arm64.tar.gz"
SHA = "050531a1c58725460cd251de1772739f0b67fb5752d27a08a4c9e267df138996"
LIBS = ["libllama.so", "libggml.so", "libggml-base.so",
        "libggml-cpu-android_armv8.0_1.so", "libggml-cpu-android_armv8.2_1.so"]
HEADERS = {
    "ggml-alloc.h": "d759012aa9a7ec0bc9b23a690d17bb42d56d839b2131d7ac3e65d45f764eac84",
    "ggml-backend.h": "9c6ae50c00c698b4433166dc2e938863c84245a57ab2db4c99601466d8b80482",
    "ggml-cpu.h": "316279e004cdeb8e6ef78599acb602bf79a8abdf897fed9fd1914808c1518c6e",
    "ggml-opt.h": "3586de1bc8a934b5c72339e2b6937b0641e8f149b512231e666f67de0736eea2",
    "ggml.h": "08e576b8622d7b44f1c790ff0b64caa986c557e977c350a9e9df999ecd1ac159",
    "gguf.h": "108cb431b4e2c04e1ff1f1f21a8588a019da7d1f24ceca610d0d1ff0e24769fa",
    "llama.h": "5709e3079e193accfc386c84cd7b0955aab0aa24278c50ef276efc4c33172191",
}


def fetch(url, path, sha):
    if not path.exists():
        subprocess.run(["curl", "-fsSL", "--proto", "=https", "--proto-redir", "=https",
                        "--retry", "3", url, "-o", path], check=True)
    if hashlib.sha256(path.read_bytes()).hexdigest() != sha:
        raise ValueError(f"Unexpected digest for {path.name}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cache", type=Path)
    args = parser.parse_args()
    tools = Path(os.environ["ANDROID_NDK_HOME"]) / "toolchains/llvm/prebuilt/linux-x86_64/bin"
    dst = ROOT / "app/src/main/jniLibs/arm64-v8a"
    dst.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as tmp:
        cache = args.cache or Path(tmp)
        inc = cache / "inc"
        inc.mkdir(exist_ok=True, parents=True)
        for name, sha in HEADERS.items():
            folder = "include" if name == "llama.h" else "ggml/include"
            fetch(f"https://raw.githubusercontent.com/ggml-org/llama.cpp/{REV}/{folder}/{name}", inc/name, sha)
        archive = cache / "android.tar.gz"
        fetch(ASSET, archive, SHA)
        with tarfile.open(archive, "r|gz") as tar:
            seen = set()
            for member in tar:
                name = Path(member.name).name
                if not member.isfile() or not (name in LIBS or name == "LICENSE"):
                    continue
                if name == "LICENSE":
                    (ROOT / "app/src/main/assets/licenses/llama.cpp.txt").write_bytes(tar.extractfile(member).read())
                    continue
                src = Path(tmp) / name
                src.write_bytes(tar.extractfile(member).read())
                subprocess.run([tools/"llvm-strip", "--strip-unneeded", "-o", dst/name, src], check=True)
                src.unlink()
                seen.add(name)
            if seen != set(LIBS):
                raise ValueError("Incomplete llama.cpp release")
        subprocess.run([tools/"aarch64-linux-android28-clang", "-std=c11", "-O2", "-Wall", "-Werror",
                        "-fPIE", "-pie", "-Wl,-z,max-page-size=16384", "-Wl,--build-id=sha1", "-s",
                        "-I", inc, ROOT/"translation/native/translate.c", "-L", dst,
                        "-lllama", "-lggml", "-lggml-base", "-o", dst/"libsubtitle_mt.so"], check=True)


if __name__ == "__main__":
    main()
