"""Offline smoke test for the desktop build of the exact subtitle translation worker."""
import argparse
import hashlib
import os
from pathlib import Path
import statistics
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
SHA = "4383ac0c3c8e476de98ff979c2a3f069f8c4fb385e7860cf2d28da896cc477c7"
PROMPT = "<｜hy_User｜>将以下文本翻译为简体中文，注意只需要输出翻译后的结果，不要额外解释：\n\n"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("executable", type=Path)
    parser.add_argument("libraries", type=Path)
    parser.add_argument("model", type=Path)
    args = parser.parse_args()
    digest = hashlib.sha256()
    with args.model.open("rb") as f:
        for data in iter(lambda: f.read(1024 * 1024), b""):
            digest.update(data)
    if digest.hexdigest() != SHA:
        raise SystemExit("请检查官方 Q4_K_M 模型")
    libs = str(args.libraries.resolve())
    examples = (ROOT / "translation/native/ja-zh.tsv").read_text().splitlines()
    times = []
    with subprocess.Popen([args.executable.resolve(), libs, args.model.resolve(), PROMPT],
                          env=dict(os.environ, LD_LIBRARY_PATH=libs), stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, encoding="utf-8") as worker:
        for i, row in enumerate(["こんにちは。\t你好。"] + examples):
            source, reference = row.split("\t")
            start = time.monotonic()
            worker.stdin.write(source + "\n")
            worker.stdin.flush()
            output = worker.stdout.readline().strip()
            if not output:
                raise SystemExit(f"第 {i} 句没有返回结果")
            elapsed = round((time.monotonic() - start) * 1000)
            print(i, source, reference, output, elapsed, sep="\t", flush=True)
            if 1 <= i <= 24:
                times.append(elapsed)
        worker.stdin.close()
        if worker.wait(timeout=15):
            raise SystemExit("翻译进程异常退出")
    print(f"首组 24 句中位数 {statistics.median(times)} ms，P90 {sorted(times)[21]} ms")


if __name__ == "__main__":
    main()
