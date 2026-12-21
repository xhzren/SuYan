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


def render(face=True, **kwargs):
    gl.paint(src, look, 180, parts, eyes if face else np.empty(0, np.float32),
             pose, [0., 0., 1., 1.], features, lids, 2, 1, 1, 1, **kwargs)
    return rgba(w, h)


original = src[:, :, ::-1]
treated = render()
assert (treated[:, :, 3] == 255).all()
assert np.count_nonzero(treated[:, :, :3] != original) > 1000
for region in [slice(0, 32), slice(-32, None)]:
    np.testing.assert_array_equal(treated[:, region, :3], original[:, region])
absent = render(False)
assert (absent[:, :, 3] == 255).all()
np.testing.assert_array_equal(absent[:, :, :3], original)
np.testing.assert_array_equal(render(), treated)
print("Opaque portrait, original background, empty face and static redraw passed")

# Hide half the aligned crop with a synthetic occluder. The final shader
# must constrain both the warp and colour passes and reset on role exit.
role = gl.Frame(256, 256)
mask = np.zeros((256, 256, 3), np.uint8)
mask[:, :128] = 255
role.upload(mask)
selected = render(role_skin=role, role_scale=256.)
np.testing.assert_array_equal(selected[:, 162:, :3], original[:, 162:])
assert np.count_nonzero(selected[:, :158, :3] != original[:, :158]) > 500
np.testing.assert_array_equal(render(), treated)
print("Role matte, occluder and exit to unrestricted playback passed")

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
