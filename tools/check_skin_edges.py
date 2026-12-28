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


def render(mesh_x, ai_x, selected):
    mask = None
    if ai_x is not None:
        values = np.zeros_like(src)
        values[:, ai_x:] = 255
        ai.upload(values)
        mask = ai
    args = dict(role_skin=mask, role_scale=256) if selected else dict(skin_masks=(mask,))
    return replay.paint(src, look, 185, edge(mesh_x), eyes, pose, [0, 0, 1, 1],
                        features, np.zeros(8, np.float32), 0, 0, 0, 0,
                        adaptive=np.ones(8, np.float32), **args)


for role in (False, True):
    for mesh_x, ai_x in ((80, 0), (0, 80), (80, None), (80, 80)):
        output = render(mesh_x, ai_x, role)
        lift = output[136, :, 1].astype(int) - src[136, :, 1]
        # Bound four-pixel steps even if both masks end in the same place.
        assert np.abs(lift[58:120]-lift[54:116]).max() <= 19, (role, mesh_x, ai_x)
        assert lift[128] >= 32, "lost whitening on the cheek"
        # The outer 6.5% of the aligned crop intentionally fades to the mesh.
        safe = np.s_[18:238, 18:52]
        np.testing.assert_array_equal(output[safe], src[safe])
        if not role and ai_x is None:
            # The independent eye light can extend beyond the mesh.
            np.testing.assert_array_equal(output[130:, :80], src[130:, :80])
        elif role or ai_x != 0:
            np.testing.assert_array_equal(output[18:238, 18:80], src[18:238, 18:80])
        np.testing.assert_array_equal(output, render(mesh_x, ai_x, role))
    np.testing.assert_array_equal(render(0, 256, role)[18:238, 18:238], src[18:238, 18:238])
print("Mesh, skin and coincident edges, cheek lift and outside pixels passed")

# Nearby people have independent segmentation results. The eye-aligned
# crops differ in both scale and position.
white, black = replay.Frame(size, size), replay.Frame(size, size)
white.upload(np.full_like(src, 255))
black.upload(np.zeros_like(src))
pair = np.tile(pose, 2)
pair[::16] = 70, 190
pair[4::16] = 112, 105
spans = np.tile(features, 2)
spans[7::8] = 165, 157
for masks, left, right in [((white, black), True, False), ((black, white), False, True)]:
    out = replay.paint(src, look, 143, edge(0), np.tile(eyes, 2), pair, [0, 0, 1, 1],
                       spans, np.zeros(16, np.float32), 0, 0, 0, 0,
                       adaptive=np.ones(16, np.float32), skin_masks=masks)
    for x, enabled in ((70, left), (190, right)):
        diff = out[136, x].astype(int)-src[136, x]
        if enabled:
            assert diff[1] > 20
        else:
            assert not diff.any()
print("Two independent skin masks passed")
