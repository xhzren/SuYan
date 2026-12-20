"""Linux GLES checks for PRESENT. Uses the same dependencies as replay.py."""
import numpy as np
from replay import Frame, draw

w, h = 256, 160
a, b, screen = [Frame(w, h) for _ in range(3)]
source = np.zeros((h, w, 3), dtype=np.uint8)
source[:, :, 0] = np.arange(w)
source[:, :, 1] = np.arange(h)[:, None]
a.upload(source)
treated = source.copy()
treated[:, :, 2] = 255
b.upload(treated)


def present(split, window):
    draw(screen, "PRESENT", Frame=b, Original=a, Window=window,
         Divider=(split, w, h, 1.0))
    # glReadPixels returns the bottom scan line first.
    return screen.read()[::-1]


for u, v, du, dv in [(0, 0, 1, 1), (.125, .375, .5, .5), (.75, 0, .25, .25)]:
    for split in [-1, 0, .25, .50, .82, 1]:
        out = present(split, (u, v, du, dv))
        # Avoid the divider / grip. Across both panels the same source pixel
        # must be visible, even when the crop is away from the image centre.
        for y in (10, 42, 130):
            for x in range(w):
                if abs(x - split * w) <= 2:
                    continue
                px = out[y, x]
                assert abs(float(px[0]) - (u*w + (x+.5)*du - .5)) <= 1
                assert abs(float(px[1]) - (v*h + (y+.5)*dv - .5)) <= 1
                assert px[2] == (0 if x < split*w else 255)
print("18 viewport and split combinations passed")
