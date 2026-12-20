"""Run DECODE with an actual external GLES texture on Mesa EGL."""
import ctypes as c
import numpy as np
import verify_shaders as sh
from replay import Frame, buf, program
from OpenGL.GL import (
    GL_ARRAY_BUFFER, GL_FLOAT, GL_TEXTURE0, GL_TRIANGLES, glActiveTexture,
    glBindBuffer, glBindTexture, glDrawArrays, glGenTextures, glUniform1i,
    glUniform2f, glUniform4f, glUniformMatrix4fv, glVertexAttribPointer,
)

# An EGLImage backed by a 2D texture acts as the external producer.
external = 0x8D65
create = sh.egl("CreateImage", sh.ptr, sh.ptr, sh.ptr, sh.integer,
               sh.ptr, sh.ptr)
destroy = sh.egl("DestroyImage", sh.integer, sh.ptr, sh.ptr)
target = sh.gl("EGLImageTargetTexture2DOES", None, sh.integer, sh.ptr)
w, h = 256, 160
pixels = np.zeros((h, w, 3), dtype=np.uint8)
pixels[:, :, 0] = np.arange(w)
pixels[:, :, 1] = np.arange(h)[:, None]
texture = Frame(w, h)
texture.upload(pixels)
image = create(sh.display, sh.ctx, 0x30B1, int(texture.id), (c.c_ssize_t * 3)(0x30D2, 1, 0x3038))
assert image
glActiveTexture(GL_TEXTURE0)
glBindTexture(external, glGenTextures(1))
target(external, image)
u = program("DECODE")
glUniform1i(u("uVideo"), 0)
glBindBuffer(GL_ARRAY_BUFFER, buf)
glVertexAttribPointer(0, 2, GL_FLOAT, False, 8, None)
count = 0
try:
    for invert in (True, False):
        transform = np.eye(4, dtype=np.float32)
        if invert:
            transform[1, 1] = -1
            transform[3, 1] = 1  # matrix is uploaded column-major
        glUniformMatrix4fv(u("uTransform"), 1, False, transform)
        for x, y, width, height in [(0, 0, w, h), (4, 23, 112, 67), (128, 80, 128, 80)]:
            out = Frame(width, height)
            out.begin()
            glUniform4f(u("uSource"), x/w, y/h, width/w, height/h)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            expected = (pixels if invert else pixels[::-1])[y:y+height, x:x+width]
            np.testing.assert_array_equal(out.read(), expected)
            count += 1
    # 4:1 reduction. Two opposite quarters of the checker are white.
    pixels[:, :, :] = 0
    pixels[0::4, :, :] = 255
    pixels[1::4, :, :] = 255
    texture.upload(pixels)
    out = Frame(w//4, h//4)
    out.begin()
    glUniform4f(u("uSource"), 0, 0, 1, 1)
    glUniform2f(u("uFootprint"), .25/out.w, .25/out.h)
    glDrawArrays(GL_TRIANGLES, 0, 3)
    assert np.max(np.abs(out.read().astype(float)-127.5)) <= 1
    print("Detector prefilter passed")
finally:
    destroy(sh.display, image)
print(count, "external texture and crop checks passed")
