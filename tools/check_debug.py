"""Screen-space debug overlays in Mesa GLES, independent of private media."""
import numpy as np
import replay as gl
from OpenGL.GL import *

w, h = 320, 180
source, mask, skin, screen = [gl.Frame(w, h) for _ in range(4)]
frame = np.zeros((h, w, 3), np.uint8)
frame[:, 160:] = 255
source.upload(frame)
mask_pixels = np.zeros_like(frame)
mask_pixels[30:150, 60:260, 1:3] = 255
mask.upload(mask_pixels)
probability = np.zeros_like(frame)
probability[:, :160] = 255
skin.upload(probability)
window = (0., 0., 1., 1.)


def layers(flags, crop=window, reliability=1., split=-1.):
    gl.draw(screen, "DEBUG", Mode=3, Layers=flags, Frame=source, Mask=mask, Skin=skin,
            Original=mask, Split=split,
            Origin=(160, 90, 1, 0), Resolution=(w, h), Window=crop, Role=(160., reliability))
    return screen.read()[::-1]


assert not layers(0).any()
a = layers(1)
assert a[60, 80, 0] > 80 and a[60, 80, 1] > 65 and not a[:28].any()
assert not layers(2, reliability=0).any()
a = layers(2)
assert a[90, 120, 1] > 90 and not a[:, 161:].any() and not a[:, :79].any()
a = layers(4)
assert a[90, 159, 2] > 200 and not a[:, :158].any() and not a[:28].any()
a = layers(4, (.25, .25, .375, .5))
assert a[90, 212:216].max() > 200 and not a[:, :209].any() and not a[:, 218:].any()
a = layers(4, split=.7)
assert a[90, 60].max() > 100 and not a[90, 150:225].any()
np.testing.assert_array_equal(source.read(), frame)
print("Debug masks, role expiry, edge detection and crop passed")


def points(crop, mode=2):
    screen.begin()
    glClear(GL_COLOR_BUFFER_BIT)
    u = gl.program("DEBUG")
    glUniform1i(u("uMode"), mode)
    glUniform1f(u("uSize"), 7.)
    glUniform4f(u("uWindow"), *crop)
    attrs = np.float32([[.375, .25, 1., .25, 0.], [.625, .75, 0., 1., .75]])
    glBindBuffer(GL_ARRAY_BUFFER, gl.vbo)
    glBufferData(GL_ARRAY_BUFFER, attrs.nbytes, attrs, GL_STREAM_DRAW)
    glEnableVertexAttribArray(1)
    glVertexAttribPointer(0, 2, GL_FLOAT, False, 20, None)
    glVertexAttribPointer(1, 3, GL_FLOAT, False, 20, gl.c_void_p(8))
    glDrawArrays(GL_POINTS if mode == 2 else GL_LINES, 0, 2)
    glDisableVertexAttribArray(1)
    return screen.read()[::-1]


a = points(window)
assert a[45, 120, 2] > 200 and a[135, 200, 1] > 200 and not a[:40].any()
a = points((.25, .125, .5, .75))
assert a[30, 80, 2] > 200 and a[150, 240, 1] > 200 and not a[:25].any()
a = points(window, 1)
assert a[88:92, 158:162].max() > 100 and not a[:40].any()
gl.draw(screen, "DEBUG", Mode=0, Text=mask)
np.testing.assert_array_equal(screen.read()[::-1], mask_pixels)
print("Landmark, line and text texture orientation and zoom passed")
