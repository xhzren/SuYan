"""GLES regression checks for the optional adaptive and display passes."""
import numpy as np
import replay

w, h = 256, 144
replay.allocate(w, h)
x, y = np.meshgrid(np.arange(w), np.arange(h))
image = np.uint8(np.array([113, 146, 198]) + ((x*y) % 31 - 15)[:, :, None])
parts = [np.float32([0, 0, 1, 1, 0, 2, 0, 1, 1, 0, 0, 2, 1, 1, 0]),
         np.empty(0, np.float32), np.empty(0, np.float32)]
features = np.float32([80, 54, 176, 54, 30, 0, 5, 0])
bounds = np.float32([0, 0, 1, 1])
eyes = np.float32([80, 54, 40, 1, 176, 54, 40, 1])
lids = np.float32([0, .14, 0, -.14] * 2)
adaptive = np.float32([.8, 1.15, .72, .82, .2, .1, .9, .2])


def render(flags, power=1., masked=True):
    look = np.zeros(32, np.float32)
    look[:8] = np.float32([.85, .8, 0, .8, .8, 0, .5, 0]) * power
    pose = np.float32([128, 54, 1, 0, 210, 112, look[3], 0, 128, 86, 128, 111,
                       look[4], 1, 1, 50])
    masks = parts if masked else [parts[1]] * 3
    return replay.paint(image, look, 160, masks, eyes, pose, bounds, features,
                        lids, 0, 0, 0, 0, adaptive=adaptive, enhance=flags)


base = render(0)
assert np.array_equal(render(127, 0), image), "zero strength must be transparent"
for flag in (1, 2, 4, 8, 16, 64):
    assert not np.array_equal(render(flag), base), flag
assert np.array_equal(render(7, masked=False), render(0, masked=False)), "skin mask leak"
assert np.array_equal(render(127), render(127)), "repeat must be deterministic"
assert np.array_equal(render(0), base), "turning all features off must restore baseline"

# Measure the residual at 2x, including the face mask, split and hard output cap.
raw, matte = replay.Frame(w, h), replay.Frame(w, h)
screen = replay.Frame(2*w, 2*h)
raw.upload(image)
mask = np.zeros_like(image)
mask[:, w//4:3*w//4, 1] = 255
matte.upload(mask)


def display(weight, split=-1):
    replay.draw(screen, "PRESENT", Frame=raw, Original=raw, FaceMask=matte,
                Window=(0, 0, 1, 1), Divider=(split, w*2, h*2, 1.), Upscale=weight)
    return screen.read().astype(int)


diff = np.abs(display(.8) - display(0.))
assert 0 < diff.max() <= 11
assert not diff[:, :110].any() and not diff[:, -110:].any()
split_diff = np.abs(display(.8, .5) - display(0., .5))
assert not split_diff[:, :w].any() and split_diff[:, w+20:].any()
raw.upload(np.full_like(image, 165))
assert np.array_equal(display(.8), display(0.))
print("Adaptive controls, zero strength, masks, split and 2x detail checks passed")
