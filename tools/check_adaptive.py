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


def render(flags, power=1., masked=True, occlusion=None):
    look = np.zeros(32, np.float32)
    look[:8] = np.float32([.85, .8, 0, .8, .8, 0, .5, 0]) * power
    pose = np.float32([128, 54, 1, 0, 210, 112, look[3], 0, 128, 86, 128, 111,
                       look[4], 1, 1, 50])
    masks = parts if masked else [parts[1]] * 3
    return replay.paint(image, look, 160, masks, eyes, pose, bounds, features,
                        lids, 0, 0, 0, 0, adaptive=adaptive, enhance=flags, occlusion=occlusion)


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

# Independent per-track AI masks gate colour, never the inverse warp.
white, black = replay.Frame(256, 256), replay.Frame(256, 256)
white.upload(np.full((256, 256, 3), 255, np.uint8))
black.upload(np.zeros((256, 256, 3), np.uint8))


def pair(left, right, flags=895, slim=0., power=1.):
    look = np.zeros(32, np.float32)
    look[0] = .75*power  # Only local smoothing is gated by the two mattes.
    pose, both_eyes, data = [], [], []
    for cx in (64, 192):
        pose.extend([cx, 54, 1, 0, 106, 98, slim, 0, cx, 79, cx, 99, 0, 1, 1, 42])
        both_eyes.extend([cx-22, 54, 19, 1, cx+22, 54, 19, 1])
        data.extend([cx-22, 54, cx+22, 54, 32, 0, 6, 225])
    return replay.paint(image, look, 145, parts, np.float32(both_eyes), np.float32(pose),
                        bounds, np.float32(data), np.tile(lids, 2), 0, 0, 0, 0,
                        adaptive=np.tile(adaptive, 2), enhance=flags, skin_masks=(left, right))


one = pair(black, white)
two = pair(white, black)
assert np.array_equal(one[:, :120], image[:, :120])
assert np.array_equal(two[:, 136:], image[:, 136:])
assert not np.array_equal(one[:, 136:], image[:, 136:])
assert not np.array_equal(two[:, :120], image[:, :120])
assert np.array_equal(pair(white, black, 127), pair(black, white, 127))
assert np.array_equal(pair(white, white, slim=.6, power=0), pair(black, black, slim=.6, power=0))
assert np.array_equal(pair(white, white, power=0), image)

# Compare a compact dark-red spot and flat neighbouring skin.
image[:] = [123, 151, 197]
image[87:90, 31:34] = [90, 110, 175]
cleaned = pair(white, white)
original = pair(white, white, 895-512)
def contrast(arr):
    return abs(arr[88, 32].astype(float) - arr[88, 23]).mean()

assert contrast(cleaned) < contrast(original), (contrast(cleaned), contrast(original))
assert np.array_equal(cleaned[88, 23], original[88, 23])
print("Two independent segmentation masks, geometry invariance and blemish attenuation passed")

# A pitch correction must follow the chin only. A turn should protect the
# compressed far eye without weakening the visible eye on the opposite side.
image[:] = np.uint8(np.array([96, 129, 173]) + ((x*7 + y*11) % 51)[:, :, None])
adaptive[:4] = 1.
adaptive[4:6] = 0.
straight = render(64)
adaptive[4] = 1.
turned = render(64)
assert np.array_equal(straight[35:64, 65:94], turned[35:64, 65:94])
assert np.any(straight[35:64, 160:190] != turned[35:64, 160:190])
adaptive[4:6] = [0., 1.]
nodded = render(64)
assert np.array_equal(straight[:68], nodded[:68])
assert np.any(straight[105:] != nodded[105:])
assert np.array_equal(render(895, 0), image)
print("Far eye, near eye, chin and zero-strength pose checks passed")

# The broad occlusion guard must not leak to the opposite cheek, or
# persist after switching off overprocessing protection.
adaptive[4:6] = 0.
left = np.float32([.6, 0, 0, 0] + [0]*4)
blocked = render(64, occlusion=left)
assert np.any(straight[:, :110] != blocked[:, :110])
assert np.array_equal(straight[:, 128:], blocked[:, 128:])
assert np.array_equal(render(0, occlusion=left), render(0))
assert np.array_equal(render(64, 0, occlusion=left), image)
assert np.array_equal(straight, render(64))
print("Local occlusion, opposite cheek and guard reset checks passed")

# Five-point profiles have no valid geometry. Even stale warp values must
# be ignored. Whitening retains the same colour response across the fallback.
def profile(light, warp=0., masked=True):
    look = np.zeros(32, np.float32)
    look[1] = light
    pose = np.float32([128, 72, 1, 0, 128, 124, warp, warp, 0, 0, 0, 0,
                       warp, .72, warp, -1])
    return replay.paint(image, look, 124, parts if masked else [parts[1]]*3, eyes,
                        pose, bounds, features, lids, 0, 0, 0, 0, adaptive=adaptive, enhance=895)


assert np.any(profile(.6) != image)
assert np.array_equal(profile(.6, 1), profile(.6))
assert np.array_equal(profile(0., 1), image)
assert np.array_equal(profile(.6, masked=False), profile(.6))
print("Profile skin mask, disabled warps and zero strength passed")
