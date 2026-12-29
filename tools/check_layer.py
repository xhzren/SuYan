"""Full-frame playback checks with the production GLES passes."""
import numpy as np
import replay as gl
from OpenGL.GL import glReadPixels, GL_RGBA, GL_UNSIGNED_BYTE

w, h = 320, 240
gl.allocate(w, h)
# Include saturated colours, fine texture and a high-contrast background.
src = np.random.default_rng(10).integers(0, 256, (h, w, 3), dtype=np.uint8)
parts = [np.float32([0, 0, 1, 1, 1, 2, 0, 1, 1, 1, 0, 2, 1, 1, 1]),
         np.empty(0, np.float32), np.empty(0, np.float32)]
look = np.zeros(32, np.float32)
look[:8] = [.75, .20, .25, .35, .35, .22, .33, .45]
eyes = np.float32([120, 90, 32, 1, 200, 90, 32, 1])
pose = np.float32([160, 90, 1, 0, 150, 89, .35, .22, 160, 136, 160, 159, .35, 1, 1, 50])
features = np.float32([120, 90, 200, 90, 30, 0, 5, 0])
lids = np.float32([0, .14, 0, -.14] * 2)


def rgba(width, height):
    data = glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE)
    return np.frombuffer(data, np.uint8).reshape(height, width, 4)


def render(face=True, image=src, recipe=look, geometry=pose, **kwargs):
    gl.paint(image, recipe, 180, parts, eyes if face else np.empty(0, np.float32),
             geometry, [0., 0., 1., 1.], features, lids, 2, 1, 1, 1, **kwargs)
    return rgba(w, h)


original = src[:, :, ::-1]
treated = render()
assert (treated[:, :, 3] == 255).all()
assert np.count_nonzero(treated[:, :, :3] != original) > 1000
whitening = np.zeros_like(look)
whitening[1] = look[1]
neutral = pose.copy()
neutral[[6, 7, 12]] = 0
transfer = render(recipe=whitening, geometry=neutral)
local = render(recipe=look-whitening)
for region in [slice(0, 32), slice(-32, None)]:
    np.testing.assert_array_equal(local[:, region, :3], original[:, region])
    np.testing.assert_array_equal(treated[:, region], transfer[:, region])
absent = render(False)
assert (absent[:, :, 3] == 255).all()
np.testing.assert_array_equal(absent[:, :, :3], original)
np.testing.assert_array_equal(render(), treated)
print("Opaque portrait, original background, empty face and static redraw passed")

# The occluder suppresses local makeup on the warped source. Whitening
# uses the same colour transfer even on the fully occluded side.
role = gl.Frame(256, 256)
mask = np.zeros((256, 256, 3), np.uint8)
mask[:, :128] = 255
role.upload(mask)
colour = render(geometry=neutral, role_skin=role, role_scale=256.)
np.testing.assert_array_equal(colour[:, 162:], transfer[:, 162:])
selected = render(recipe=look-whitening, role_skin=role, role_scale=256.)
unpainted = render(recipe=np.zeros_like(look), role_scale=256.)
np.testing.assert_array_equal(selected[:, 162:], unpainted[:, 162:])
assert np.count_nonzero(selected[:, :158] != unpainted[:, :158]) > 500
without_matte = render(recipe=look-whitening, role_scale=256.)
# A role using a complete recipe must sample whitening after the warp.
# Remove all local colour controls while keeping the same geometry.
geometry_light = whitening.copy()
geometry_light[3:6] = look[3:6]
warped_colour = render(recipe=geometry_light, role_skin=role, role_scale=256.)
mixed = render(role_skin=role, role_scale=256.)
np.testing.assert_array_equal(mixed[:, 162:], warped_colour[:, 162:])
np.testing.assert_array_equal(mixed[:, :72], transfer[:, :72])
np.testing.assert_array_equal(mixed[196:], transfer[196:])
assert np.count_nonzero(mixed[:, 162:] != selected[:, 162:]) > 500
for frame in (selected, without_matte):
    np.testing.assert_array_equal(frame[196:, :, :3], original[196:])
    np.testing.assert_array_equal(frame[:, :72, :3], original[:, :72])
np.testing.assert_array_equal(render(False, role_skin=role, role_scale=256.)[:, :, :3], original)
np.testing.assert_array_equal(render(), treated)
print("Role matte, occluder and exit to unrestricted playback passed")

# Encode source coordinates in two colour channels. Stress the combined
# slimming, cheek, jaw and head edits with a moving hard segmentation edge.
yy, xx = np.indices((h, w))
grid = np.uint8(np.stack([np.clip(xx-32, 0, 255), yy, np.zeros_like(xx)], axis=2))
shape = np.zeros_like(look)
shape[8:13] = [.30, .20, .10, .10, .60]
shape[31] = 2
for angle in (0., .42, -.53):
    tilted = neutral.copy()
    tilted[2:4] = np.cos(angle), np.sin(angle)
    tilted[6] = .60
    params = dict(image=grid, recipe=shape, geometry=tilted, role_scale=256.)
    warped = render(**params)
    assert np.count_nonzero(warped[:, :, :3] != grid[:, :, ::-1]) > 1000
    # No backwards sampling or large jumps across the rim.
    for channel, axis in [(2, 1), (1, 0)]:
        step = np.diff(warped[:, :, channel].astype(int), axis=axis)
        assert step.min() >= 0 and step.max() <= 2
    for region in [slice(0, 48), slice(-48, None)]:
        np.testing.assert_array_equal(warped[:, region, :3], grid[:, region, ::-1])
    for edge in (0, 86, 128, 176, 256):
        mask.fill(0)
        mask[:, :edge] = 255
        role.upload(mask)
        np.testing.assert_array_equal(render(role_skin=role, **params), warped)
np.testing.assert_array_equal(render(), treated)
print("Selected-role displacement stays continuous and independent of segmentation")

# In Film.paint the no-face fast path copies the selected frame. The latest
# capture and the previous display target deliberately contain different IDs.
for width, height in [(721, 1601), (1440, 3200), (3840, 2160)]:
    older, latest, output, screen = [gl.Frame(width, height) for _ in range(4)]
    source = np.empty((height, width, 3), np.uint8)
    source[:, :, 0] = np.arange(width, dtype=np.uint8)
    source[:, :, 1] = np.arange(height, dtype=np.uint8)[:, None]
    source[:, :, 2] = 17
    older.upload(source)
    source[:, :, 2] = 93
    latest.upload(source)
    for frame, marker in [(older, 17), (latest, 93)]:
        gl.draw(output, "COPY_FRAG", Src=frame)
        gl.draw(screen, "PRESENT", Frame=output, Original=frame,
                Window=(0, 0, 1, 1), Divider=(-1, width, height, 1.))
        pixels = rgba(width, height)[::-1]
        assert (pixels[:, :, 3] == 255).all()
        assert (pixels[:, :, 0] == marker).all()
        assert np.array_equal(pixels[:, :, 1], source[:, :, 1])
        assert np.array_equal(pixels[:, :, 2], source[:, :, 0])
    print(width, height, "full-resolution copy and drain passed")
