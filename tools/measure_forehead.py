"""Measure the fixed d0 and d18 test regions. See DEVELOPMENT.md for preparation."""
import argparse
from pathlib import Path
import tempfile
from unittest.mock import patch

import numpy as np
import replay


def measure(path):
    # Use the original renderer on identical landmarks, varying only the
    # colour gate. No identity enrollment or verification occurs in this test.
    paint = replay.paint
    samples = {"generic": [], "role": [], "mesh": []}

    def evaluate(im, look, height, parts, eyes, pose, bounds, features, lids, *styles,
                 adaptive, skin_masks):
        if len(pose) != 16 or not skin_masks or skin_masks[0] is None:
            raise ValueError("Expected a single close-up with a skin mask")
        cx, cy, ex, ey, width, chin = pose[:6]
        y, x = np.indices(im.shape[:2])
        x, y = x-cx, y-cy
        u, v = (x*ex+y*ey)/width, (y*ex-x*ey)/chin
        look = np.zeros(32, np.float32)
        look[:2] = .8, .8
        pose = pose.copy()
        pose[[6, 7, 12]] = 0
        variants = {"generic": dict(skin_masks=skin_masks),
                    "role": dict(role_scale=features[7], role_skin=skin_masks[0]),
                    "mesh": {}}
        for name, kwargs in variants.items():
            out = paint(im, look, height, parts, eyes, pose, bounds, features, lids,
                        0, 0, 0, 0, adaptive=adaptive, **kwargs)
            diff = np.abs(out.astype(float)-im)
            bands = [diff[(abs(u) < .11) & (v >= a) & (v < a+.05)].mean()
                     for a in np.arange(-1.2, -.24, .05)]
            samples[name].append(np.round(bands, 2))
        return im

    with tempfile.TemporaryDirectory() as tmp, patch.object(replay, "paint", evaluate):
        replay.run(path, Path(tmp)/"frames", "冻龄", skin=True, capture_filter=True)
    for name, data in samples.items():
        if len(data) != 6:
            raise ValueError("Expected exactly six measured frames")
        values = np.array(data)
        print(f"{path.name} {name} forehead_mean={values[:, 12:14].mean():.2f} "
              f"hair_max_band_mean={values[:, 5:9].max():.2f}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("clips", type=Path, nargs="+")
    for clip in ap.parse_args().clips:
        measure(clip)
