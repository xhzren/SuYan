"""Measure colour and texture on the four published Volcengine still charts.

Pass a local original PNG (see BEAUTY_AUDIT.md). No network access. A chart
is an illustration at unknown settings, not output from a known Douyin build.
"""
import argparse
import csv
import hashlib
from pathlib import Path
import tempfile
from unittest.mock import patch

import cv2
import numpy as np

import replay

# SHA-256 -> panel width, usable height without captions, panel count, knob
CHARTS = {
    "6b6ceeea6463b9f821bd6d013cb9f64e5bc725348ad9eb03e4ca75b7bfe22d12": (1476, 1570, 2, 0),
    "a35d783a37b11bcc432896bd08602bb7ae73368b283526add8bfd386fc7bcb0d": (1500, 1570, 4, 1),
    "7cf0ab17370bc8a1dc7a4535960eff52795cb6e825475a82dcc749a16defbb83": (1000, 990, 11, 26),
    "2dd0bbcd87b703092a9f9d58f8c9a2bb5f8f5fda005c30847e0aaf5fcc8c51b9": (1000, 990, 5, 27),
}
# Reference panel (zero is the original), our style ID, reference label.
PAIRS = {
    0: [(1, 0, "磨皮")],
    1: [(1, 0, "自然暖白"), (2, 0, "白皙冷白"), (3, 0, "粉白")],
    26: [(1, 1, "珊瑚色"), (2, 2, "西柚色"), (3, 3, "豆沙粉"), (4, 4, "元气橘"), (6, 5, "复古红")],
    27: [(1, 1, "日常"), (2, 2, "甜橙")],
}
# x0, y0, x1, y1 in the original panel. Left/right as viewed.
REGIONS = {
    0: {"前额": (622, 455, 822, 580), "右侧脸颊": (914, 885, 1025, 1007), "背景": (28, 50, 160, 150)},
    1: {"前额": (720, 273, 868, 355), "左侧脸颊": (617, 595, 706, 698),
        "右侧脸颊": (902, 595, 1000, 694), "下巴": (790, 915, 882, 958),
        "上臂": (1260, 1220, 1410, 1440), "手部": (922, 1309, 1008, 1410), "背景": (66, 420, 282, 752)},
    26: {"下唇": (462, 690, 541, 701), "上唇": (463, 666, 535, 674),
         "口周": (407, 635, 588, 724), "脸颊": (312, 520, 395, 566)},
    27: {"左侧脸颊": (326, 509, 398, 581), "右侧脸颊": (604, 509, 676, 581), "前额": (463, 267, 552, 347)},
}


def align(original, target):
    # A single similarity transform corrects chart layout. Never warp individual features.
    a, b = [cv2.cvtColor(im, cv2.COLOR_BGR2GRAY) for im in (original, target)]
    p = cv2.goodFeaturesToTrack(a, 600, .01, 16, blockSize=9)
    q, valid, _ = cv2.calcOpticalFlowPyrLK(a, b, p, None, winSize=(25, 25))
    m, inliers = cv2.estimateAffinePartial2D(p[valid == 1], q[valid == 1], ransacReprojThreshold=1.5)
    if m is None or inliers.sum() < len(p) / 2:
        raise ValueError("Insufficient alignment support")
    print(f"Matching corners {inliers.sum()}/{len(p)}, transform {m.ravel().round(4)}")
    return cv2.warpAffine(target, m, a.shape[::-1], flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP)


def metrics(image, rect):
    x, y, right, bottom = rect
    roi = image[y:bottom, x:right]
    rgb = np.mean(roi, axis=(0, 1))[::-1]
    gray = cv2.cvtColor(roi, cv2.COLOR_BGR2GRAY).astype(np.float32)
    high = gray - cv2.GaussianBlur(gray, (0, 0), 2)
    return np.array([*rgb, rgb @ [.299, .587, .114], high.std()])


def compare(src, output, skin=False, match_tones=False):
    data = src.read_bytes()
    chart = CHARTS.get(hashlib.sha256(data).hexdigest())
    if not chart:
        raise ValueError("Unrecognised chart, expected an unmodified reference PNG")
    w, h, count, knob = chart
    pixels = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
    assert pixels.shape[1] == count * w and pixels.shape[0] >= h
    original = pixels[:h, :w].copy()
    paint = replay.paint
    rows = []

    def measure(image, look, height, parts, eyes, pose, bounds, features, lids, *styles, **params):
        # Use replay's decoded image, Kotlin mesh and GLES context at the
        # neutral baseline. Only photometric controls can reuse this pose.
        assert np.array_equal(image, original) and not look.any() and not params["enhance"]
        assert len(eyes) == 8 and not any(styles) and pose[15] > 0
        if skin:
            matte = params["skin_masks"][0]
            if matte is None or matte.complexion[1] <= 0:
                raise ValueError("No valid complexion measurement")
            print("Segmented hue and confidence", matte.complexion)
        for panel, code, title in PAIRS[knob]:
            if knob == 1 and match_tones:
                params["whiten_tone"] = panel - 1
            reference = align(original, pixels[:h, panel*w:(panel+1)*w].copy())
            for level in ("官网", 0, 25, 50, 75, 100):
                if level == "官网":
                    result = reference
                else:
                    values = look.copy()
                    values[knob] = level / 100
                    result = paint(image, values, height, parts, eyes, pose, bounds, features, lids,
                                   0, code if knob == 26 else 0, code if knob == 27 else 0, 0, **params)
                    if level == 0:
                        np.testing.assert_array_equal(result, original)
                for name, rect in REGIONS[knob].items():
                    baseline = metrics(original, rect)
                    delta = metrics(result, rect) - baseline
                    rows.append((title, name, level, *baseline.round(3), *delta.round(3)))
        return image

    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "original.png"
        if not cv2.imwrite(str(path), original):
            raise OSError("Cannot write temporary panel")
        with patch.object(replay, "paint", side_effect=measure):
            replay.run(path, Path(directory) / "baseline", None, whiten_only=0, skin=skin)
    if len(rows) != len(PAIRS[knob]) * 6 * len(REGIONS[knob]):
        raise RuntimeError("Expected one registered face and one frame")
    with output.open("x", encoding="utf-8", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(("item", "area", "source", "R", "G", "B", "Y", "HF", "dR", "dG", "dB", "dY", "dHF"))
        writer.writerows(rows)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--skin", action="store_true", help="Estimate colour from the local skin model")
    parser.add_argument("--match-tones", action="store_true", help="Pair whitening panels with natural, cool and pink")
    args = parser.parse_args()
    cv2.setNumThreads(2)
    compare(args.input, args.output, args.skin, args.match_tones)
