"""Single-control GLES diagnostics. No video, face model or third-party app is run."""
import argparse
import csv
from pathlib import Path

import cv2
import numpy as np

import replay

# Look.kt order, then Makeup.kt non-zero IDs in each of the four remaining slots.
SINGLES = ("磨皮 美白 红润 自然瘦脸 大眼 瘦鼻 清晰 唇色 小脸 窄脸 瘦颧骨 下颌 小头 "
           "额头 法令纹 瞳孔大小 眼睑下至 黑眼圈 鼻翼 鼻梁 微笑 嘴形 嘴巴位置 嘴巴宽度 丰上唇 白牙").split()
STYLES = {
    26: ("口红", "珊瑚色 西柚色 豆沙粉 元气橘 复古红"),
    27: ("腮红", "日常 甜橙 蔷薇 知性 冻伤"),
    28: ("眼妆", "经典 冰透 美拉德 韩漫"),
    29: ("立体", "自然 英俊 水光 V脸 减龄"),
}
BIDIRECTIONAL = {13, 15, 16, 18, 19, 21, 22, 23, 24}
# Only these branches have no colour term. On a ramp their B/G values encode
# sampled x/y to one pixel, including 8-bit output rounding.
WARP = {3, 4, 5, 8, 9, 10, 11, 12, 13, 15, 16, 18, 20, 21, 22, 23, 24}
SIZE = 256


def cases():
    for i, label in enumerate(SINGLES):
        yield i, 0, label
    for i, (group, styles) in STYLES.items():
        for code, title in enumerate(styles.split(), 1):
            yield i, code, group + "·" + title


def ellipse(x, y, rx, ry, rgb):
    theta = np.linspace(0, 2 * np.pi, 65)
    rim = np.stack([x + rx * np.cos(theta), y + ry * np.sin(theta)], axis=1)
    centre = np.broadcast_to([x, y], rim[:-1].shape)
    xy = np.stack([centre, rim[:-1], rim[1:]], axis=1).reshape(-1, 2)
    return np.float32(np.column_stack([xy / SIZE, np.tile(rgb, (len(xy), 1))])).ravel()


def masks():
    skin = ellipse(128, 113, 86, 104, (1, 1, 0))
    holes = [ellipse(x, 95, 18, 6, (0, 1, 1)) for x in (88, 168)]
    holes.append(ellipse(128, 171, 32, 13, (0, 1, 1)))
    return [skin, np.concatenate(holes), ellipse(128, 171, 32, 13, (0, 0, 1))]


def patterns():
    y, x = np.indices((SIZE, SIZE))
    flat = np.full((SIZE, SIZE, 3), [109, 137, 186], np.uint8)
    detail = 12 * np.sin(x * 1.7) + 9 * np.cos(y * 1.1) - 26 * ((x % 16 == 0) | (y % 16 == 0))
    grid = (flat + detail[..., None]).astype(np.uint8)
    grid[((x - 128) / 32)**2 + ((y - 171) / 13)**2 < 1] = [79, 75, 172]
    grid[((x - 128) / 23)**2 + ((y - 171) / 5)**2 < 1] = [150, 177, 184]
    ramp = np.uint8(np.stack([x, y, np.full_like(x, 180)], axis=2))
    return {"grid": grid, "flat": flat, "xy": ramp}


def render(image, parts, i, code, level, *, opening=.28, gap=12):
    look = np.zeros(32, np.float32)
    look[i] = level / 100
    look[31] = 1 if i == 3 else 0  # Natural slimming palette, no other defaults.
    # Frontal unit gains, following FaceMesh.setStrengths.
    pose = np.float32([128, 95, 1, 0, 174, 116, look[3], look[5], 128, 139, 128, 171, look[4], 1, 1, 64])
    eye = min(1, max(.15, opening * 4.5))  # Portrait.kt eye aperture clamp.
    eyes = np.float32([88, 95, 34, eye, 168, 95, 34, eye])
    features = np.float32([88, 95, 168, 95, 48, gap, 6, SIZE])
    lids = np.float32([0, opening / 2, 0, -opening / 2] * 2)
    styles = [code if i == slot else 0 for slot in (28, 26, 27, 29)]
    return replay.paint(image, look, 210, parts, eyes, pose, np.float32([0, 0, 1, 1]),
                        features, lids, *styles, enhance=0)


def measure(image, result, is_ramp):
    diff = result.astype(np.int16) - image
    delta = np.abs(diff).max(axis=2)
    peak = np.hypot(diff[:, :, 0], diff[:, :, 1]).max() if is_ramp else None
    return (np.count_nonzero(delta), int(delta.max()), round(np.abs(diff).mean(), 5),
            round(float(peak), 2) if is_ramp else "")


def probe(output, write_maps=False):
    replay.allocate(SIZE, SIZE)
    sources, parts = patterns(), masks()
    rows, seen = [], set()
    output.mkdir(parents=True, exist_ok=False)
    for i, code, label in cases():
        levels = (-50, -25, 0, 25, 50) if i in BIDIRECTIONAL else (0, 25, 50, 75, 100)
        for pattern, image in sources.items():
            signed = set()
            for level in levels:
                result = render(image, parts, i, code, level)
                stats = measure(image, result, i in WARP and pattern == "xy")
                rows.append((i, code, label, pattern, level, *stats))
                if level == 0 or (i in WARP and pattern == "flat"):
                    assert stats[0] == 0, (label, pattern, level, stats)
                if pattern == "grid" and i in BIDIRECTIONAL:
                    signed.add(result.tobytes())
                if pattern == "grid" and level == levels[-1]:
                    assert stats[0] > 0, label
                    signature = result.tobytes()
                    assert signature not in seen, label
                    seen.add(signature)
                if write_maps and pattern == "grid":
                    delta = cv2.absdiff(image, result).max(axis=2)
                    if not cv2.imwrite(str(output / f"{i}-{code}-{level}.png"), delta):
                        raise OSError("Cannot write difference map")
            if pattern == "grid" and i in BIDIRECTIONAL:
                assert len(signed) == len(levels), label
    with (output / "response.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(("index", "style", "label", "pattern", "level", "pixels_changed",
                         "max_channel_delta", "mean_abs_channel_delta", "max_shift_px"))
        writer.writerows(rows)
    print(f"{len(seen)} distinct endpoints, {len(rows)} measurements")
    # Same warm pixels inside and outside a face, then a neutral control.
    for bgr in ([109, 137, 186], [137, 137, 137]):
        field = np.full_like(sources["flat"], bgr)
        white = render(field, parts, 1, 0, 100)
        assert np.all(white == white[0, 0])
        print("Whitening", bgr, "BGR ->", white[0, 0].tolist())
    # Vary only the supplied geometry, keeping the test texture fixed.
    image = sources["grid"]
    for slot, code, label in cases():
        if slot in (25, 28):
            params = {"gap": 0} if slot == 25 else {"opening": 0}
            closed = render(image, parts, slot, code, 100, **params)
            print(label, "closed", measure(image, closed, False)[0], "pixels changed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new directory for response.csv")
    parser.add_argument("--maps", action="store_true", help="write per-pixel max absolute channel deltas")
    args = parser.parse_args()
    probe(args.output, args.maps)
