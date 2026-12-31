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

# Cover the entire destination with a centred, aspect-preserving crop.
# Check all pixels including the very first and last rows and columns.
for tw, th in [(256, 160), (160, 256), (180, 180), (333, 105), (123, 267)]:
    target = Frame(tw, th)
    scale = max(tw / w, th / h)
    du, dv = tw / (scale * w), th / (scale * h)
    draw(target, "PRESENT", Frame=b, Original=a,
         Window=((1 - du) / 2, (1 - dv) / 2, du, dv),
         Divider=(-1, tw, th, 1.0))
    rgb = target.read()[::-1].astype(float)
    xs = (np.arange(tw) - (tw - 1) / 2) / scale + (w - 1) / 2
    ys = (np.arange(th) - (th - 1) / 2) / scale + (h - 1) / 2
    assert np.max(np.abs(rgb[:, :, 0] - xs)) <= 1
    assert np.max(np.abs(rgb[:, :, 1] - ys[:, None])) <= 1
    assert np.all(rgb[:, :, 2] == 255)
print("5 edge-to-edge centre crop checks passed")

# Export keeps the axis at its visible fraction without stamping touch UI.
draw(screen, "PRESENT", Frame=b, Original=a, Window=(0, 0, 1, 1),
     Divider=(.25, w, h, 1.), HideGrip=1)
clean = screen.read()[::-1]
assert np.all(clean[:, :w//4-2, 2] == 0)
assert np.all(clean[:, w//4+2:, 2] == 255)
assert np.all(clean[:, w//4-1, 2] > 100)
draw(screen, "PRESENT", Frame=b, Original=a, Window=(0, 0, 1, 1),
     Divider=(.25, w, h, 1.), HideGrip=0)
assert np.any(screen.read()[::-1] != clean)
print("Export divider retains position and omits the drag handle")

# One-pixel bars from a native phone capture. Verify that a small-window
# draw cannot lower the resolution of a subsequent full-screen draw.
pw, ph = 1440, 3200
bars = np.zeros((ph, pw, 3), dtype=np.uint8)
bars[:, ::4, 0] = 255
bars[::4, :, 1] = 255
bars[:, 1::2, 2] = 255
video, full = Frame(pw, ph), Frame(pw, ph)
video.upload(bars)
mini = Frame(pw // 4, ph // 4)


def preview(target, step):
    draw(target, "PRESENT", Frame=video, Original=video, Window=(0, 0, 1, 1),
         Divider=(-1, target.w, target.h, 1.), PreviewStep=step, Upscale=0.)
    return target.read()[::-1]


# At 4:1, a single bilinear fetch misses every thin blue/green line.
plain = preview(mini, (0., 0.))
filtered = preview(mini, (1. / pw, 1. / ph))
assert plain[:, :, :2].max() < 2
assert np.abs(filtered.astype(np.int16) - [64, 64, 128]).max() <= 1
np.testing.assert_array_equal(preview(full, (0., 0.)), bars)
print("1440x3200 exact full-screen output and 4:1 preview line filtering passed")

# Both sides of a floating axis must downsample identically. A second
# colour channel identifies the beauty half independently of filtering.
adjusted = bars.copy()
adjusted[:, :, 2] = 240
beauty = Frame(pw, ph)
beauty.upload(adjusted)
step = (1. / pw, 1. / ph)
for split in (.2, .5, .85):
    draw(mini, "PRESENT", Frame=beauty, Original=video, Window=(0, 0, 1, 1),
         Divider=(split, mini.w, mini.h, 1.), PreviewStep=step, Upscale=0., HideGrip=0)
    pair = mini.read()[::-1].astype(np.int16)
    x = round(split * mini.w)
    assert np.abs(pair[:, :x-16] - [64, 64, 128]).max() <= 1
    assert np.abs(pair[:, x+16:] - [64, 64, 240]).max() <= 1
print("Small preview divider filters both source and beauty at the same footprint")
