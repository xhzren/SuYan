"""A mesh or AI boundary crossing a flat cheek must not paint a white seam."""
import numpy as np
import replay

size = 256
replay.allocate(size, size)
src = np.full((size, size, 3), [78, 105, 151], np.uint8)
eyes = np.float32([88, 104, 28, 1, 168, 104, 28, 1])
pose = np.float32([128, 104, 1, 0, 185, 110, 0, 0, 128, 135, 128, 172, 0, 1, 1, 40])
features = np.float32([88, 104, 168, 104, 30, 0, 5, 256])
look = np.zeros(32, np.float32)
look[1] = .8
empty = np.empty(0, np.float32)
ai = replay.Frame(size, size)


def edge(left):
    def vertex(x, y, value):
        return [x/size, y, value, value, 0]

    # A foreshortened contour ramps to full coverage in six pixels.
    a, b = (vertex(left, y, 0) for y in (0, 1))
    c, d = (vertex(left+6, y, 1) for y in (0, 1))
    e, f = (vertex(size, y, 1) for y in (0, 1))
    return [np.float32(a+b+c+c+b+d+c+d+e+e+d+f), empty, empty]


def render(mesh_x, ai_x, selected, **kwargs):
    mask = None
    if ai_x is not None:
        values = np.zeros_like(src)
        values[:, ai_x:] = 255
        ai.upload(values)
        mask = ai
    args = dict(role_skin=mask, role_scale=256) if selected else dict(skin_masks=(mask,))
    return replay.paint(src, look, 185, edge(mesh_x), eyes, pose, [0, 0, 1, 1],
                        features, np.zeros(8, np.float32), 0, 0, 0, 0,
                        adaptive=np.ones(8, np.float32), **args, **kwargs)


# Only whitening is enabled. Even a completely stale segmentation or a
# moving geometry boundary must leave a uniform warm input spatially flat.
reference = render(80, None, False)
assert np.ptp(reference, axis=(0, 1)).max() == 0
np.testing.assert_allclose(reference[136, 128], [99, 126, 168], atol=1)
for role in (False, True):
    for mesh_x, ai_x in ((80, 0), (0, 80), (80, None), (80, 80)):
        output = render(mesh_x, ai_x, role)
        lift = output[136, :, 1].astype(int) - src[136, :, 1]
        assert 20 <= lift[128] <= 22, "cheek lift outside the calibrated range"
        np.testing.assert_array_equal(output, reference)
        np.testing.assert_array_equal(output, render(mesh_x, ai_x, role))
    np.testing.assert_array_equal(render(0, 256, role), reference)
print("Moving mesh, segmentation, role and repeated whitening passed")

# Only protect a detected bystander. The subject, the edge of the subject's
# matte and the rest of the image must see the very same colour transfer.
def with_other(weight):
    return render(80, 256, True, other_face=(.75, .5, .125, .16, weight))

protected = with_other(1.)
np.testing.assert_array_equal(protected[88:168, 160:224], src[88:168, 160:224])
np.testing.assert_array_equal(protected[:, :138], reference[:, :138])
np.testing.assert_array_equal(protected[:50], reference[:50])
assert np.abs(np.diff(protected[128, :, 1].astype(int))).max() <= 3
np.testing.assert_allclose(with_other(.5), (reference.astype(int)+protected)/2, atol=1)
np.testing.assert_array_equal(with_other(0.), reference)
np.testing.assert_array_equal(render(80, 256, False), reference)
print("Other face protection, soft transition, expiry and deselection passed")

# In isolation, local controls still follow independent segmentation.
look[1] = 0
look[2] = 1
# The eye-aligned crops differ in both scale and position.
white, black = replay.Frame(size, size), replay.Frame(size, size)
white.upload(np.full_like(src, 255))
black.upload(np.zeros_like(src))
pair = np.tile(pose, 2)
pair[::16] = 70, 190
pair[8::16] = pair[10::16] = pair[::16]
pair[4::16] = 112, 105
spans = np.tile(features, 2)
spans[7::8] = 165, 157
for masks, left, right in [((white, black), True, False), ((black, white), False, True)]:
    out = replay.paint(src, look, 143, edge(0), np.tile(eyes, 2), pair, [0, 0, 1, 1],
                       spans, np.zeros(16, np.float32), 0, 0, 0, 0,
                       adaptive=np.ones(16, np.float32), skin_masks=masks)
    for x, enabled in ((103, left), (159, right)):
        diff = out[136, x].astype(int)-src[136, x]
        if enabled:
            assert diff[2] > 10
        else:
            assert not diff.any()
print("Two independent skin masks passed")

# Warm wall, skin, blue fabric, neutrals, bright highlights and saturated red.
look[:] = 0
for k, rgb in enumerate(((138, 110, 89), (144, 88, 74), (33, 37, 58), (130, 130, 130),
                         (251, 246, 242), (218, 12, 17), (10, 6, 5), (243, 213, 193))):
    src[k*32:(k+1)*32] = rgb[::-1]
def trial(level):
    look[1] = level/100
    common = render(72, 52, False)
    np.testing.assert_array_equal(render(150, 256, True), common)
    return common.astype(int)

np.testing.assert_array_equal(trial(0), src)
full = trial(100)
np.testing.assert_array_equal(full[64:224], src[64:224])
assert 18 <= full[12, 200, 1] - src[12, 200, 1] <= 25
assert 17 <= full[48, 110, 1] - src[48, 110, 1] <= 24
assert full[224:].max() < 255
for level in (25, 50, 75):
    np.testing.assert_allclose(trial(level), src + (full-src)*(level/100), atol=1)
# A local adjustment must not truncate the transfer outside its mask.
look[1] = 1
look[14] = .25  # nasolabial fill is invisible outside the mesh
mixed = render(100, 80, False)
np.testing.assert_array_equal(mixed[:, :60], full[:, :60])
# Local effect masked off in one run, enabled in another. Both the early
# return outside the selected face and a fully hidden cheek see the curve.
np.testing.assert_array_equal(render(100, 256, True), full)
np.testing.assert_array_equal(render(100, 0, True)[:, :60], full[:, :60])
print("Whitening strength, neutral colours, saturation and highlights passed")

# Identical centre colour, different surrounding colours. The warm field
# should fall off around a small patch without leaking into cool neighbours.
look[:] = 0
src[:] = [74, 88, 144]
broad = trial(100)
src[:] = [58, 37, 33]
src[108:148, 108:148] = [74, 88, 144]
patch = trial(100)
assert 88 < patch[128, 128, 1] < broad[128, 128, 1] - 5
np.testing.assert_array_equal(patch[:108], src[:108])
np.testing.assert_array_equal(trial(0), src)
np.testing.assert_array_equal(trial(100), patch)
# Changing face scale must not resize the source colour field.
pose[4:6] = 38, 46
np.testing.assert_array_equal(render(100, 105, False), patch)
print("Whitening neighbourhood, neutral surround and scale invariance passed")
