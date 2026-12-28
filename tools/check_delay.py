"""Exercise the projection delay shaders with actual R8/RG8 attachments on Mesa."""
import numpy as np
from replay import Frame, draw
from OpenGL import GL as gl


def plane(w, h, chroma):
    target = Frame(w, h)
    gl.glBindTexture(gl.GL_TEXTURE_2D, target.id)
    gl.glTexImage2D(gl.GL_TEXTURE_2D, 0, gl.GL_RG8 if chroma else gl.GL_R8,
                    w, h, 0, gl.GL_RG if chroma else gl.GL_RED, gl.GL_UNSIGNED_BYTE, None)
    assert gl.glCheckFramebufferStatus(gl.GL_FRAMEBUFFER) == gl.GL_FRAMEBUFFER_COMPLETE
    return target


for w, h in [(1080, 2400), (1920, 1080), (721, 405), (405, 721)]:
    src, dest = Frame(w, h), Frame(w, h)
    y = plane(w, h, False)
    uv = plane((w+1)//2, (h+1)//2, True)
    im = np.zeros((h, w, 3), dtype=np.uint8)
    im[:, :, 0] = np.linspace(0, 255, w)
    im[:, :, 1] = np.linspace(255, 0, h)[:, None]
    im[:, :, 2] = 130
    for i in range(3):
        if i == 1:
            # A single-pixel luma checkerboard should survive 4:2:0 intact.
            im[:] = ((np.arange(h)[:, None] + np.arange(w)) % 2 * 255)[:, :, None]
        if i == 2:
            im[:] = (29, 112, 218)
        src.upload(im)
        draw(y, "BUFFER_PACK", Src=src, Chroma=0)
        draw(uv, "BUFFER_PACK", Src=src, Chroma=1)
        draw(dest, "BUFFER_UNPACK", Y=y, UV=uv)
        error = np.abs(dest.read().astype(np.int16) - im)
        assert error.max() <= (0 if i == 1 else 4), (w, h, i, error.max())
    print(f"{w}x{h} gradient, single-pixel luma and color passed")


def sequence(path):
    """Hold a second of frames in actual GPU planes and compare each on readback."""
    from collections import deque
    import cv2
    cap = cv2.VideoCapture(path)
    fps = round(cap.get(cv2.CAP_PROP_FPS))
    assert 1 <= fps <= 60
    width, height = (int(cap.get(k)) for k in (cv2.CAP_PROP_FRAME_WIDTH, cv2.CAP_PROP_FRAME_HEIGHT))
    src, out = Frame(width, height), Frame(width, height)
    ring = [(plane(width, height, False), plane((width+1)//2, (height+1)//2, True))
            for _ in range(fps)]
    frames = deque()
    psnr = []

    def display():
        reference, y, uv = frames.popleft()
        draw(out, "BUFFER_UNPACK", Y=y, UV=uv)
        psnr.append(cv2.PSNR(reference, out.read()))

    for i in range(2 * fps):
        ok, raw = cap.read()
        assert ok
        if len(frames) == fps:
            display()
        y, uv = ring[i % fps]
        src.upload(raw)
        draw(y, "BUFFER_PACK", Src=src, Chroma=0)
        draw(uv, "BUFFER_PACK", Src=src, Chroma=1)
        frames.append((raw, y, uv))
    cap.release()
    while frames:
        display()
    print(f"{width}x{height}, {fps} slots, {len(psnr)} frames, minimum PSNR {min(psnr):.2f} dB")
    assert min(psnr) > 30


if __name__ == "__main__":
    import sys
    if len(sys.argv) > 1:
        sequence(sys.argv[1])
