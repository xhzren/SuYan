"""Isolated small-face checks on the production GLES inverse sampling map."""
import numpy as np

import replay
from probe_beauty import masks, patterns, SIZE

replay.allocate(SIZE, SIZE)
grid = patterns()["xy"]  # B and G encode the sampled source x and y.
parts = masks()


def render(centres=(128,), level=100, width=176, angle=0., profile=False,
           outline=None, role=False, src=grid, **kwargs):
    axis = np.array([np.cos(angle), np.sin(angle)])
    down = np.array([-axis[1], axis[0]])
    pose, eyes, features = [], [], []
    for cx in centres:
        origin = np.array([cx, 95])
        left, right = origin - .23*width*axis, origin + .23*width*axis
        pose.extend([*origin, *axis, width, .67*width, 0, 0,
                     *(origin + .25*width*down), *(origin + .44*width*down),
                     0, 1, 1, -1 if profile else .33*width])
        eyes.extend([*left, width*.18, 1, *right, width*.18, 1])
        features.extend([*left, *right, 50, 10, 5, 256])
    look = np.zeros(32, np.float32)
    look[8] = level/100
    return replay.paint(src, look, 1.25*width, parts, np.float32(eyes), np.float32(pose),
                        np.float32([0, 0, 1, 1]), np.float32(features),
                        np.zeros(len(eyes), np.float32), 0, 0, 0, 0, enhance=0,
                        role_scale=256 if role else 0, lower_face=outline, **kwargs)


def ordered(image):
    for channel, axis in ((0, 1), (1, 0)):
        step = np.diff(image[:, :, channel].astype(int), axis=axis)
        assert step.min() >= 0 and step.max() <= 2, (channel, step.min(), step.max())


source = patterns()["grid"]
for opts in (dict(level=0), dict(centres=()), dict(profile=True)):
    np.testing.assert_array_equal(render(src=source, **opts), source)
for role in (True, False):
    full = render(role=role)
    ordered(full)
    np.testing.assert_array_equal(full, render(role=role))
    # Preserve the upper forehead, eyebrows and both eyes, including texture.
    textured = render(role=role, src=source)
    np.testing.assert_array_equal(textured[:104, 74:182], source[:104, 74:182])
    displacement = full.astype(int) - grid
    nose, mouth, chin = displacement[[139, 171, 210], 128, 1]
    assert 0 < nose < mouth < chin and 4 <= chin <= 7, (nose, mouth, chin)
    assert displacement[150, 65, 0] < -1 and displacement[150, 191, 0] > 1
    for strength in (25, 50, 75):
        np.testing.assert_allclose(render(role=role, level=strength),
                                   grid + displacement*strength/100, atol=1)
    for angle in (-1.57, -.52, 0., .52, 1.57):
        for side in (-1, 1):
            shape = np.float32([side*.15, side*.1, .35, side*.06])
            tilted = render(angle=angle, outline=shape, role=role)
            ordered(tilted)
            # The chin follows head roll, including a horizontal face.
            down = np.array([-np.sin(angle), np.cos(angle)])
            x, y = np.rint([128, 95] + 114*down).astype(int)
            delta = tilted[y, x, :2].astype(int) - grid[y, x, :2]
            assert delta @ down >= 3
print("Small face: neutral, skin-only, eye anchors, cheek squeeze, lift, roll and strength passed")

# The role path uses a coarse exclusion region for the non-selected face.
protected = render(role=True, other_face=(.75, .60, .13, .18, 1.))
np.testing.assert_array_equal(protected[120:185, 165:220], grid[120:185, 165:220])
assert np.any(protected[135:180, 53:98] != grid[135:180, 53:98])
ordered(protected)
for centres, width in [((76, 180), 105), ((80, 176), 132), ((70, 177), 115), ((85, 166), 118)]:
    result = render(centres, width=width)
    ordered(result)
    np.testing.assert_array_equal(render(centres[::-1], width=width), result)
    assert np.any(result != grid)
print("Small face: other-person protection, overlapping cheeks and detection order passed")
