#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Score the Japanese CLI on local FLEURS files without collecting audio or transcripts."""
import argparse
import io
from pathlib import Path
import re
import subprocess
import tarfile
import unicodedata as ud

import numpy as np
from scipy.io import wavfile
from scipy.signal import lfilter


def recordings(archive, tsv, count):
    rows = [line.split("\t") for line in tsv.read_text(encoding="utf-8").splitlines()]
    refs = {row[1]: row[3] for row in rows}
    with tarfile.open(archive, "r|gz") as tar:
        for entry in tar:
            name = Path(entry.name).name
            if not entry.isfile() or name not in refs:
                continue
            rate, x = wavfile.read(io.BytesIO(tar.extractfile(entry).read()))
            if rate != 16000 or x.ndim != 1 or x.dtype != np.float32 or not np.isfinite(x).all():
                raise ValueError(name)
            yield x.clip(-1, 1), refs[name]
            count -= 1
            if count == 0:
                return
    raise ValueError("Not enough labelled recordings")


def units(text):
    text = ud.normalize("NFKC", text).casefold()
    return [c for c in text if ud.category(c)[0] in "LNM"]


def edits(ref, hyp):
    prev = list(range(len(hyp) + 1))
    for i, x in enumerate(ref, 1):
        row = [i]
        for j, y in enumerate(hyp, 1):
            row.append(min(prev[j] + 1, row[-1] + 1, prev[j - 1] + (x != y)))
        prev = row
    return prev[-1]


def pcm(x, condition, seed):
    if "noise" in condition:
        z = lfilter([0.049922035, -0.095993537, 0.050612699, -0.004408786],
                    [1, -2.494956002, 2.017265875, -0.522189400],
                    np.random.default_rng(seed).normal(size=len(x)))
        y = x + z * np.sqrt(np.mean(x.astype(float)**2) / (10 * np.mean(z*z)))
        x = (y / max(1, np.max(abs(y)))).astype(np.float32)
    if "quiet" in condition and x.any():
        x = x / np.max(abs(x)) * 0.003
    return np.clip(x * 32768, -32768, 32767).round().astype("<i2").tobytes()


def stamp(value):
    h, m, s, ms = map(int, re.split("[:,]", value))
    return ((h * 60 + m) * 60 + s) * 1000 + ms


def captions(srt):
    lines = srt.decode("utf-8").splitlines()
    end = 0
    for i in range(0, len(lines), 4):
        number, timing, text, gap = lines[i:i+4]
        start, stop = map(stamp, timing.split(" --> "))
        if not (int(number) == i // 4 + 1 and end <= start < stop and text.strip() and not gap):
            raise ValueError("Invalid SRT sequence")
        end = stop
        yield text


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("archive", "tsv", "model", "vad"):
        parser.add_argument(name, type=Path)
    parser.add_argument("engines", nargs="+", type=Path)
    parser.add_argument("--count", type=int, default=40)
    parser.add_argument("--seed", type=int, default=2080)
    args = parser.parse_args()
    data = list(recordings(args.archive, args.tsv, args.count))
    for mode in ("clean", "noise", "noisequiet", "quiet"):
        for engine in args.engines:
            errors = total = cues = empty = 0
            for i, (x, text) in enumerate(data):
                srt = subprocess.check_output([engine.resolve(), args.model, args.vad, "ja"],
                                              input=pcm(x, mode, args.seed + i))
                lines = list(captions(srt))
                ref = units(text)
                total += len(ref)
                errors += edits(ref, units("".join(lines)))
                cues += len(lines)
                empty += not lines
            print(engine.name, mode, f"CER {errors}/{total} = {errors/total:.2%}",
                  f"cues {cues}, empty {empty}/{len(data)}", flush=True)


if __name__ == "__main__":
    main()
