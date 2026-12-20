"""Pixel tests for the actual GLES correction layer, including alpha."""
import numpy as np
import replay as gl
from OpenGL.GL import glUniform1i, glReadPixels, GL_RGBA, GL_UNSIGNED_BYTE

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


def render(layer, face=True):
    loc = gl.program("FINAL_FRAG")
    glUniform1i(loc("uLayer"), int(layer))
    gl.paint(src, look, 180, parts, eyes if face else np.empty(0, np.float32),
             pose, [0., 0., 1., 1.], features, lids, 2, 1, 1, 1)
    raw = glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE)
    return np.frombuffer(raw, np.uint8).reshape(h, w, 4).astype(float)


original = src[:, :, ::-1].astype(float)
treated = render(False)
layer = render(True)
assert (treated[:, :, 3] == 255).all()
assert not render(True, False).any()
assert not layer[:, :32].any() and not layer[:, -32:].any()
rgb, alpha = layer[:, :, :3], layer[:, :, 3:]
assert np.all(rgb <= alpha), "not premultiplied"
assert (alpha > 0).sum() > 1000
for opacity in (0, .45, .78, 1):
    composite = opacity * rgb + original * (1 - opacity * alpha / 255)
    expected = original + opacity * (treated[:, :, :3] - original)
    assert np.abs(expected - composite).max() <= 1.51
assert np.array_equal(render(False), treated)
print("Transparent background, missing face, premultiplication and 4 blends passed")
