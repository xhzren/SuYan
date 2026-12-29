"""Measure one short, isolated whitening slider sweep against local GLES output.

Produces a CSV for review. Match frames by structure, independent of intensity.
All geometry and slider coordinates refer to the specific capture under test.
"""
import argparse
import csv
from pathlib import Path

import cv2
import numpy as np

from compare_whitening import crop, rectangle


def frames(path, limit=None):
    video = cv2.VideoCapture(str(path))
    try:
        if not video.isOpened():
            raise ValueError(f"Cannot open {path.name}")
        for i in range(limit if limit else int(video.get(cv2.CAP_PROP_FRAME_COUNT))):
            ok, frame = video.read()
            if not ok:
                raise ValueError(f"Could not decode {path.name} at frame {i}")
            yield frame
    finally:
        video.release()


def slider(frame, geometry):
    left, right, y = geometry
    if not (24 <= y < frame.shape[0]-25 and 0 <= left < right < frame.shape[1]):
        raise ValueError("Check knob centres and slider row")
    offset = max(0, left-64)
    track = frame[y-24:y+25, offset:right+30]
    _, x = np.where(track.min(axis=2) > 215)
    if not x.size or np.ptp(x) > 100:
        raise ValueError("Unclear slider position. Check the capture for overlays")
    return int(np.clip(round((x.mean()+offset-left)*100/(right-left)), 0, 100))


def descriptor(frame):
    small = cv2.resize(frame, (128, 224), interpolation=cv2.INTER_AREA)
    gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY).astype(np.float32)
    high = (gray-cv2.GaussianBlur(gray, (0, 0), 2.6))[3:-5, 2:-2].ravel()
    return high / max(np.linalg.norm(high), 1.e-8)


def grid(frame):
    # Reduce sensitivity to the recording codec and subpixel offsets.
    return cv2.GaussianBlur(frame, (9, 9), 1.7)[4::6, 4::6, ::-1].astype(np.float32)


def compare(args):
    w, h = args.crop[2]//2, args.crop[3]//2
    scale, tx, ty = args.transform
    matrix = np.float32([[scale, 0, tx], [0, scale, ty]])

    def align(frame):
        return cv2.warpAffine(frame, matrix, (w, h), flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP,
                              borderMode=cv2.BORDER_REPLICATE)

    source = np.stack([descriptor(align(f)) for f in frames(args.source, args.limit)])
    refs, levels, rows = [], [], []
    for frame in frames(args.recording):
        levels.append(slider(frame, args.slider))
        image = cv2.resize(crop(frame, args.crop), (w, h), interpolation=cv2.INTER_AREA)
        scores = source @ descriptor(image)
        j = int(scores.argmax())
        rows.append((j, float(scores[j])))
        refs.append(grid(image))
    if not rows:
        raise ValueError("Empty recording")
    targets = {j for j, score in rows}
    originals = {i: grid(align(f)) for i, f in enumerate(frames(args.source, max(targets)+1)) if i in targets}
    with args.report.open("x", newline="", encoding="utf-8") as file:
        out = csv.writer(file)
        out.writerow(["reference_frame", "source_frame", "level", "slider", "correlation", "Y_MAE", "RGB_MAE"])
        for i, (j, score) in enumerate(rows):
            level = levels[max(0, i-args.lag)]
            # With --steps, use the exact GLES frame for every slider value.
            # Otherwise interpolate between source and 100 for screening.
            path = (args.steps / f"{i:06d}.png" if args.steps else args.full / f"{j:06d}.png")
            image = cv2.imread(str(path))
            if image is None:
                raise FileNotFoundError(path)
            output = grid(align(image))
            if not args.steps:
                output = originals[j] + (output-originals[j])*(level/100)
            error = output-refs[i]
            y = np.abs(error @ [.299, .587, .114]).mean()
            out.writerow([i, j, level, levels[i], f"{score:.6f}", f"{y:.5f}", f"{np.abs(error).mean():.5f}"])
    print(len(rows), "frames, minimum correlation", round(min(s for j, s in rows), 4))
    print("Inspect weak, repeated or nonmonotonic matches before using the report.")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    for name in ("source", "recording", "report"):
        ap.add_argument(name, type=Path)
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument("--full", type=Path, help="isolated 100 output indexed by source frame (linear estimate)")
    mode.add_argument("--steps", type=Path, help="actual slider outputs indexed by recording frame")
    ap.add_argument("--limit", type=int, required=True, help="number of source frames to search from the start")
    ap.add_argument("--crop", type=rectangle, required=True, help="recording video rectangle x,y,width,height")
    ap.add_argument("--transform", type=float, nargs=3, required=True, metavar=("SCALE", "TX", "TY"),
                    help="map half-size cropped recording coordinates to the decoded source")
    ap.add_argument("--slider", type=int, nargs=3, required=True, metavar=("LEFT", "RIGHT", "Y"))
    ap.add_argument("--lag", type=int, default=0, help="estimated display lag in recording frames")
    args = ap.parse_args()
    if args.limit < 1 or args.lag < 0 or args.transform[0] <= 0:
        ap.error("expected a positive frame limit and scale and a nonnegative lag")
    cv2.setNumThreads(1)
    compare(args)
