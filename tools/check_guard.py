"""Exercise screen sampling, Kotlin grouping, contour and final GLES warp.

Uses synthetic geometry only. Run after ./gradlew compileDebugKotlin.
"""
import struct
import subprocess
import cv2
import numpy as np
import replay as gl


def ellipse():
    # Independent face outline in the same format as FaceMesh.ring.
    vertices = []
    def emit(i, scale, weight):
        a = i * np.pi / 18
        vertices.extend(((144 + 94*scale*np.cos(a))/288,
                         (225 + 115*scale*np.sin(a))/480, weight, 0, 0))
    for i in range(36):
        emit(i, 0, 1)
        emit(i, .92, 1)
        emit(i+1, .92, 1)
        emit(i, .92, 1)
        emit(i, 1.32, 0)
        emit(i+1, .92, 1)
        emit(i+1, .92, 1)
        emit(i, 1.32, 0)
        emit(i+1, 1.32, 0)
    return np.float32(vertices)


def check(k):
    w, h = 288*k, 480*k
    gl.allocate(w, h)
    yy, xx = np.indices((h, w))
    base = np.empty((h, w, 3), np.uint8)
    base[:, :, 0] = 72 + xx//(4*k)
    base[:, :, 1] = 110 + yy//(6*k)
    base[:, :, 2] = 151 + (xx+yy)//(10*k)
    parts = [np.float32([0, 0, 1, 1, 1, 2, 0, 1, 1, 1, 0, 2, 1, 1, 1]),
             np.empty(0, np.float32), np.empty(0, np.float32)]
    pose = np.float32([144*k, 209*k, 1, 0, 188*k, 131*k, .68, .25,
                       144*k, 255*k, 144*k, 285*k, .4, 1, 1, 54*k])
    eyes = np.float32([101*k, 209*k, 36*k, 1, 187*k, 209*k, 36*k, 1])
    look = np.zeros(32, np.float32)
    look[:8] = [.68, .48, .35, .68, .4, .25, .3, .4]
    look[8:13] = [.33, .12, .26, .2, .25]
    outline = ellipse()

    def draw(src, field=None):
        return gl.paint(src, look, 230*k, parts, eyes, pose, (0., 0., 1., 1.),
                        np.zeros(8, np.float32), np.zeros(8, np.float32),
                        0, 0, 0, 0, outline if field is not None else None, field)

    def sample(j, src, t):
        j.stdin.write(struct.pack(">i", t) + gl.screen_sample(src).tobytes())
        j.stdin.flush()
        return gl.read_clearance(j.stdout)

    cmd = gl.mesh_command()
    cmd.insert(1, "-Dlumina.guardOnly=true")
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as j:
        j.stdin.write(struct.pack(">ii", gl.x, gl.y))
        first = sample(j, base, 0)
        normal = draw(base, first)
        assert first.min() == 255
        np.testing.assert_array_equal(normal[:65*k], base[:65*k])
        cheek = np.s_[234*k:247*k, 92*k:105*k]
        assert np.abs(normal[cheek].astype(int)-base[cheek]).mean() > 2
        for n, color in enumerate(((255, 255, 255), (0, 222, 255), (0, 0, 0)), 1):
            src = base.copy()
            origin = ((105-19*n)*k, 292*k)
            if n != 3:
                cv2.putText(src, "AB 123", origin, 0, .73*k, (0, 0, 0), 4*k)
            cv2.putText(src, "AB 123", origin, 0, .73*k, color, 2*k)
            cv2.circle(src, (228*k, 243*k), 12*k, (32, 36, 249), -1)
            cv2.circle(src, (228*k, 243*k), 13*k, (255, 255, 255), 2*k)
            # Low-contrast line with no bright pixels or text outline.
            src[313*k:315*k, 28*k:260*k] -= 55
            field = sample(j, src, n*33)
            guarded = draw(src, field)
            graphics = np.any(src != base, axis=2)
            assert np.count_nonzero(draw(src)[graphics] != src[graphics]) > 1000
            np.testing.assert_array_equal(guarded[graphics], src[graphics])
            np.testing.assert_array_equal(guarded[cheek], normal[cheek])
        # Use the earlier sample again, as happens on a one-frame delay.
        np.testing.assert_array_equal(draw(base, first), normal)
        recovering = sample(j, base, 132)
        assert recovering.min() > 0
        for t in range(165, 495, 33):
            recovered = sample(j, base, t)
        np.testing.assert_array_equal(draw(base, recovered), normal)
        j.stdin.write(struct.pack(">i", -1))
        j.stdin.flush()
    assert j.returncode == 0
    print(w, h, "moving type, button, bar, uncovered cheek and release passed")


for scale in (1, 5):
    check(scale)
