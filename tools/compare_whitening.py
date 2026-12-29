"""Compare isolated GLES replay with fixed regions in a local screen recording.

The pairs CSV is reviewed manually: reference_frame,source_frame,level (zero
based). Both video and screenshots stay local. This reports observations, not
proof of identical algorithms or of which effects were enabled in the reference.
"""
import argparse
import csv
from collections import defaultdict
from pathlib import Path

import cv2
import numpy as np


def rectangle(text):
    values = tuple(int(v) for v in text.split(","))
    if len(values) != 4 or min(values[:2]) < 0 or min(values[2:]) <= 0:
        raise argparse.ArgumentTypeError("expected x,y,width,height")
    return values


def crop(im, rect):
    x, y, w, h = rect
    if x+w > im.shape[1] or y+h > im.shape[0]:
        raise ValueError(f"{rect} outside {im.shape[:2]}")
    return im[y:y+h, x:x+w]


def samples(path, wanted, rect):
    cap = cv2.VideoCapture(str(path))
    try:
        for i in range(max(wanted)+1):
            if not cap.grab():
                raise ValueError(f"{path.name} stopped before frame {i}")
            if i in wanted:
                ok, im = cap.retrieve()
                if not ok:
                    raise ValueError(f"could not decode frame {i}")
                yield i, crop(im, rect)
    finally:
        cap.release()


def compare(args):
    with args.pairs.open(encoding="utf-8-sig") as f:
        rows = [(int(r["reference_frame"]), int(r["source_frame"]), int(r["level"]))
                for r in csv.DictReader(f)]
    if not rows or any(min(i, j, level) < 0 or level > 100 for i, j, level in rows):
        raise ValueError("expected nonnegative frame numbers and levels in 0..100")
    if len({row[0] for row in rows}) != len(rows):
        raise ValueError("duplicate reference frame")
    regions = [rectangle(r) for r in args.region]

    def measure(im):
        # Coordinates in the cropped reference, not in the enclosing phone UI.
        resized = cv2.resize(im, args.reference_crop[2:], interpolation=cv2.INTER_LINEAR)
        return np.array([cv2.mean(crop(resized, r))[:3][::-1] for r in regions])

    raw = {i: measure(im) for i, im in samples(args.source, {r[1] for r in rows}, args.source_crop)}
    pairs = {i: (j, level) for i, j, level in rows}
    data = defaultdict(list)
    for i, frame in samples(args.reference, pairs, args.reference_crop):
        j, level = pairs[i]
        path = args.replay / str(level) / f"{j:06d}.png"
        output = cv2.imread(str(path))
        if output is None:
            raise FileNotFoundError(path)
        data[level].append([raw[j], measure(frame), measure(crop(output, args.source_crop))])
    print("level frames region source_Y reference_Y replay_Y mean_abs_Y_error mean_abs_RGB_error")
    for level, items in sorted(data.items()):
        rgb = np.array(items)
        y = rgb @ np.array([.299, .587, .114])
        for k, name in enumerate(args.region):
            values = [*y[:, :, k].mean(axis=0), abs(y[:, 1, k]-y[:, 2, k]).mean(),
                      abs(rgb[:, 1, k]-rgb[:, 2, k]).mean()]
            print(level, len(items), name, *(f"{v:.2f}" for v in values))


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    for name in ("source", "reference", "pairs", "replay"):
        ap.add_argument(name, type=Path)
    ap.add_argument("--reference-crop", type=rectangle, required=True)
    ap.add_argument("--source-crop", type=rectangle, required=True)
    ap.add_argument("--region", action="append", required=True, metavar="X,Y,W,H")
    compare(ap.parse_args())
