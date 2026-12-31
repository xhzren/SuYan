"""Isolated GLES checks for the 0.28 whitening cube and colour reference."""
import numpy as np

import replay
from probe_beauty import masks, patterns, SIZE

replay.allocate(SIZE, SIZE)
parts = masks()
eyes = np.float32([88, 95, 34, 1, 168, 95, 34, 1])
features = np.float32([88, 95, 168, 95, 48, 12, 6, SIZE])
pose = np.float32([128, 95, 1, 0, 174, 116, 0, 0, 128, 139, 128, 171, 0, 1, 1, 64])
mask = replay.Frame(SIZE, SIZE)
mask2 = replay.Frame(SIZE, SIZE)
field = patterns()["flat"]
mask.upload(np.full_like(field, 255))
mask2.upload(np.full_like(field, 255))


def render(src, tone=0, strength=1., *, skin=(), role=False, valid=True, controls=False):
    look = np.zeros(32, np.float32)
    look[1] = strength
    if controls:
        look[0], look[2], look[6] = .7, .35, .4
    count = max(1, len(skin))
    locations = np.tile(pose, count)
    if count == 2:
        locations[::16] = [64, 192]
    return replay.paint(src, look, 210, parts, np.tile(eyes, count) if valid else eyes[:0],
                        locations, (0, 0, 1, 1), np.tile(features, count),
                        np.zeros(8 * count, np.float32), 0, 0, 0, 0, enhance=0,
                        skin_masks=() if role else skin, role_scale=SIZE if role else 0,
                        role_skin=skin[0] if role else None, whiten_tone=tone)


grid = patterns()["grid"]
baseline = render(grid, strength=0, controls=True)
for mode in range(4):
    np.testing.assert_array_equal(render(grid, mode, 0), grid)
    np.testing.assert_array_equal(render(grid, mode, valid=False), grid)
    np.testing.assert_array_equal(render(grid, mode, 0, controls=True), baseline)
    full = render(grid, mode)
    np.testing.assert_array_equal(render(grid, mode), full)
    for level in (.25, .5, .75):
        np.testing.assert_allclose(render(grid, mode, level), grid+(full.astype(float)-grid)*level, atol=1)

# Even across slice boundaries and bright highlights, a one-code input step
# must not suddenly change the colour transfer. Verify the neutral axis too.
ramp = np.arange(SIZE, dtype=int)[None, :, None]
neutral = np.broadcast_to(ramp, field.shape).astype(np.uint8)
gradient = np.broadcast_to(np.clip(ramp + [-18, 0, 45], 0, 255), field.shape).astype(np.uint8)
for mode in range(4):
    np.testing.assert_array_equal(render(neutral, mode), neutral)
    output = render(gradient, mode)
    assert np.abs(np.diff(output.astype(int), axis=1)).max() <= 4, mode
    assert (output >= gradient).all(), mode
natural, cool, pink, legacy = [render(field, code)[128, 128].astype(int) for code in range(4)]
assert cool[0] > natural[0] > 109
assert pink[2] > natural[2] > cool[2]
np.testing.assert_array_equal(legacy, [138, 165, 203])
print("Zero, no face, isolated strength, cube interpolation, greys and legacy passed")

# Move two hard edges over the same uniform skin. Keep the estimated hue
# locked. Repaint through both general and selected-role shader bindings.
mask.complexion = (.64, 1.)
for code in range(4):
    reference = render(field, code)
    for x in range(0, SIZE+1, 8):
        values = np.zeros_like(field)
        values[:, x:] = 255
        mask.upload(values)
        for role in (False, True):
            np.testing.assert_array_equal(render(field, code, skin=(mask,), role=role), reference)
print("33 moving mask positions × 4 tones × both role bindings passed")

# A low-red ochre wall differs from the measured complexion. A second
# reliable colour match should preserve a different subject's skin.
ochre = np.full_like(field, [89, 130, 163])
mask.complexion = (.82, 1.)
mask2.complexion = (.45, 1.)
fixed = render(ochre)
filtered = render(ochre, skin=(mask,))
assert filtered[120, 120, 1] - 130 < (fixed[120, 120, 1] - 130) * .4
np.testing.assert_array_equal(render(ochre, skin=(mask, mask2)), fixed)
np.testing.assert_array_equal(render(ochre, skin=(mask2, mask)), fixed)
np.testing.assert_array_equal(render(ochre, 3, skin=(mask,)), render(ochre, 3))
print("Different hue, second reference, face order and legacy isolation passed")

# A verified patch may run colour without a mesh. On fresh zero-face
# frames and on disabling the effect the output must still be the input.
def colour(src, code, baseline=False):
    return replay.white_pass(src, 1., code, (0.,)*4, (0., 0., 1., 1.), (0.,)*5,
                             valid=False, baseline=baseline)


rng = np.random.default_rng(12)
frames = [(np.array([85, 107, 124]) + rng.integers(-1, 2, field.shape)).astype(np.uint8)
          for _ in range(2)]
for code in range(4):
    np.testing.assert_array_equal(colour(grid, code), render(grid, code))
    np.testing.assert_array_equal(render(grid, code, valid=False), grid)
    np.testing.assert_array_equal(render(grid, code, 0), grid)
    def changes(before):
        a, b = [colour(src, code, before).astype(int) - src for src in frames]
        return np.abs(b-a).mean(), a.mean()
    old, original = changes(True)
    new, current = changes(False)
    assert abs(original-current) < .25 and current > 1., (original, current)
    if code == 3:
        np.testing.assert_array_equal(colour(grid, code), colour(grid, code, True))
    else:
        assert new < old*.75, (code, old, new)
print("Verified colour, stable strength, noise rejection and history-free bypass passed")
