"""Offline SDR video regression on Linux Mesa. No audio, no speed claims.
The Android decoder, asynchronous scheduler and screen output are intentionally
outside this test. MeshStream uses Kotlin code from the current Gradle build.
"""

import argparse, os, pathlib, struct, subprocess

os.environ.setdefault("PYOPENGL_PLATFORM", "egl")
import numpy as np, cv2, mediapipe as mp
from mediapipe.tasks.python import vision
import verify_shaders as sh
from OpenGL.GL import *
from ctypes import c_void_p

folder = sh.folder
M = {}


def program(name):
    if name not in M:
        path = folder / (name + ".frag")
        v = "MASK_VERT.vert" if name == "MASK_FRAG" else "FULLSCREEN_VERT.vert"
        p = glCreateProgram()
        glAttachShader(p, sh.compile((folder / v).read_text(), True))
        glAttachShader(p, sh.compile(path.read_text(), False))
        glBindAttribLocation(p, 0, "aPos")
        if name == "MASK_FRAG":
            glBindAttribLocation(p, 1, "aVal")
        glLinkProgram(p)
        sh.check(p, True)
        M[name] = p
    p = M[name]
    glUseProgram(p)
    return lambda n: glGetUniformLocation(p, n)


class Frame:
    def __init__(self, x, y, fp=False):
        self.w = x
        self.h = y
        self.id = glGenTextures(1)
        glBindTexture(GL_TEXTURE_2D, self.id)
        for mode in [GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER]:
            glTexParameteri(GL_TEXTURE_2D, mode, GL_LINEAR)
        for mode in [GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T]:
            glTexParameteri(GL_TEXTURE_2D, mode, GL_CLAMP_TO_EDGE)
        glTexImage2D(
            GL_TEXTURE_2D,
            0,
            GL_RGBA16F if fp else GL_RGBA8,
            x,
            y,
            0,
            GL_RGBA,
            GL_HALF_FLOAT if fp else GL_UNSIGNED_BYTE,
            None,
        )
        self.fb = glGenFramebuffers(1)
        self.begin()
        glFramebufferTexture2D(
            GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, self.id, 0
        )
        assert glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE

    def begin(self):
        glBindFramebuffer(GL_FRAMEBUFFER, self.fb)
        glViewport(0, 0, self.w, self.h)

    def upload(self, im):
        glBindTexture(GL_TEXTURE_2D, self.id)
        glTexSubImage2D(
            GL_TEXTURE_2D,
            0,
            0,
            0,
            self.w,
            self.h,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            cv2.cvtColor(im, cv2.COLOR_BGR2RGBA),
        )

    def read(self):
        self.begin()
        pixels = glReadPixels(0, 0, self.w, self.h, GL_RGBA, GL_UNSIGNED_BYTE)
        return cv2.cvtColor(
            np.frombuffer(pixels, np.uint8).reshape(self.h, self.w, 4),
            cv2.COLOR_RGBA2BGR,
        )


buf, vbo = glGenBuffers(2)
glBindBuffer(GL_ARRAY_BUFFER, buf)
glBufferData(GL_ARRAY_BUFFER, 24, np.float32([-1, -1, 3, -1, -1, 3]), GL_STATIC_DRAW)
glEnableVertexAttribArray(0)
glClearColor(0, 0, 0, 1)


def mask(dest, parts):
    dest.begin()
    program("MASK_FRAG")
    glClear(GL_COLOR_BUFFER_BIT)
    glBindBuffer(GL_ARRAY_BUFFER, vbo)
    glVertexAttribPointer(0, 2, GL_FLOAT, False, 20, None)
    glEnableVertexAttribArray(1)
    glVertexAttribPointer(1, 3, GL_FLOAT, False, 20, c_void_p(8))
    glEnable(GL_BLEND)
    glBlendFunc(GL_ONE, GL_ONE)
    for data, op in zip(parts, [GL_MAX, GL_MIN, GL_MAX]):
        glBlendEquation(op)
        glBufferData(GL_ARRAY_BUFFER, data.nbytes, data, GL_STREAM_DRAW)
        glDrawArrays(GL_TRIANGLES, 0, len(data) // 5)
    glDisable(GL_BLEND)
    glBlendEquation(GL_FUNC_ADD)
    glDisableVertexAttribArray(1)


def draw(dest, name, **args):
    dest.begin()
    u = program(name)
    j = 0
    for n, x in args.items():
        key = "u" + n
        if isinstance(x, Frame):
            glActiveTexture(GL_TEXTURE0 + j)
            glBindTexture(GL_TEXTURE_2D, x.id)
            glUniform1i(u(key), j)
            j += 1
        elif isinstance(x, tuple):
            (glUniform2f if len(x) == 2 else glUniform4f)(u(key), *x)
        elif isinstance(x, int):
            glUniform1i(u(key), x)
        elif isinstance(x, np.ndarray):
            if len(x):
                if n == "JawRad":
                    glUniform1fv(u(key + "[0]"), len(x), x)
                else:
                    glUniform4fv(u(key + "[0]"), len(x) // 4, x)
        else:
            glUniform1f(u(key), x)
    glBindBuffer(GL_ARRAY_BUFFER, buf)
    glVertexAttribPointer(0, 2, GL_FLOAT, False, 8, None)
    glDrawArrays(GL_TRIANGLES, 0, 3)


def allocate(width, height):
    global w, h, x, y, raw, out, tmp, aux, mean, ab, matte, analysis, clearance
    w, h = width, height
    r = min(1, 480 / max(w, h))
    x, y = max(4, int(w * r + 0.5)), max(4, int(h * r + 0.5))
    raw, out = Frame(w, h), Frame(w, h)
    tmp, aux, mean, ab = (Frame(x, y, True) for _ in range(4))
    matte = Frame(x, y)
    analysis = Frame(x, y)
    clearance = Frame(max(1, x//3), max(1, y//3))


def screen_sample(im):
    raw.upload(im)
    draw(analysis, "SCREEN_SAMPLE", Src=raw, Step=(1/x, 1/y))
    data = glReadPixels(0, 0, x, y, GL_RGBA, GL_UNSIGNED_BYTE)
    return np.frombuffer(data, np.uint8).reshape(y, x, 4)


def read_clearance(stream):
    data = stream.read(clearance.w * clearance.h)
    return np.frombuffer(data, np.uint8).reshape(clearance.h, clearance.w)


def paint(im, look, height, parts, eyes, pose, bounds, features, lids, eye_style, lip_style, blush_style, contour_style, field=None):
    smooth, light, blush, slim, eye, nose, detail, lip = look[:8]
    raw.upload(im)
    dx = 1 / x
    dy = 1 / y
    step = max(0.35, min(48, max(4, height * 0.035)) * x / w / 6)
    draw(tmp, "DOWN_FRAG", Src=raw, Step=(dx / 3, dy / 3))
    draw(aux, "BOX_FRAG", Tex=tmp, Dir=(step * dx, 0))
    draw(mean, "BOX_FRAG", Tex=aux, Dir=(0, step * dy))
    draw(tmp, "AB_FRAG", Mean=mean, Eps=0.0014 + 0.0050 * smooth * smooth)
    draw(aux, "BOX_FRAG", Tex=tmp, Dir=(step * dx, 0))
    draw(ab, "BOX_FRAG", Tex=aux, Dir=(0, step * dy))
    radius = max(2.8, min(22, height * 0.015))
    draw(tmp, "NEIGHBOURS", Src=raw, Radius=(radius / w, radius / h))
    mask(matte, parts)
    if field is not None:
        clearance.upload(cv2.cvtColor(field, cv2.COLOR_GRAY2BGR))
    draw(
        out,
        "FINAL_FRAG",
        Src=raw,
        Mean=mean,
        AB=ab,
        Mask=matte,
        Guarded=int(field is not None),
        Clearance=clearance,
        Fine=tmp,
        Content=tuple(bounds),
        SrcSize=(w, h),
        OutTexel=(1 / w, 1 / h),
        Smooth=smooth,
        Whiten=light,
        Ruddy=blush,
        Lip=lip,
        Sharpen=detail,
        Extended=int(np.any(look[8:30])),
        Adjust=look[8:],
        Features=features,
        FaceCount=len(eyes) // 8,
        Eyes=eyes,
        Lids=lids,
        EyeStyle=eye_style,
        LipStyle=lip_style,
        BlushStyle=blush_style,
        ContourStyle=contour_style,
        Pose=pose,
    )
    return out.read()


def mesh_command():
    root = pathlib.Path(__file__).resolve().parents[1]
    cache = pathlib.Path(
        os.environ.get("GRADLE_USER_HOME", pathlib.Path.home() / ".gradle")
    )
    lib = next(
        cache.glob(
            "caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar"
        )
    )
    cp = os.pathsep.join([str(root / "app/build/tmp/kotlin-classes/debug"), str(lib)])
    return ["java", "-cp", cp, str(root / "tools/MeshStream.java")]


def run(path, dest, preset, sample_ms=0, track_only=False, eye=None, strength=None, cosmetics=None, check_layer=False, captions=False, lag_ms=0):
    args = mesh_command() + [preset]
    if check_layer:
        args.insert(1, "-Dlumina.checkLayer=true")
        args.insert(1, f"-Dlumina.lagMs={lag_ms}")
    if captions:
        if not check_layer:
            raise ValueError("Caption protection requires shared playback")
        args.insert(1, "-Dlumina.captions=true")
    selections = dict(cosmetics or {})
    if eye is not None:
        selections["eye"] = (eye, strength)
    for slot, (style, value) in selections.items():
        args.extend([slot.upper(), style.upper(), "" if value is None else str(value)])
    cap = cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise ValueError("Cannot open input")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30
    size = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    limit = 3200 if check_layer else 1920
    if max(size) > limit:
        raise ValueError(f"Use an SDR input with long edge <={limit}px")
    allocate(*size)
    # A large shared input uses four bilinear taps like DECODE on Android.
    # SCREEN_SAMPLE has the same RGB taps and keeps graphics in alpha.
    prefilter = check_layer and w > 2*x and h > 2*y
    dest.mkdir(parents=True, exist_ok=False)
    opts = vision.FaceLandmarkerOptions(
        base_options=mp.tasks.BaseOptions(
            model_asset_path=str(folder.parent / "face_landmarker.task")
        ),
        running_mode=vision.RunningMode.VIDEO,
        num_faces=2,
    )
    local_opts = vision.FaceLandmarkerOptions(
        base_options=mp.tasks.BaseOptions(
            model_asset_path=str(folder.parent / "face_landmarker.task")
        ),
        running_mode=vision.RunningMode.IMAGE,
        min_face_detection_confidence=0.48,
        num_faces=2,
    )
    count = 0
    last = -sample_ms
    previous_ms = -1
    with (
        (dest / "tracking.csv").open("w", encoding="utf-8") as log,
        vision.FaceLandmarker.create_from_options(opts) as detector,
        vision.FaceLandmarker.create_from_options(local_opts) as local,
        subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as j,
    ):

        def get(fmt):
            data = j.stdout.read(struct.calcsize(fmt))
            if not data:
                raise RuntimeError(
                    "MeshStream stopped. Run ./gradlew compileDebugKotlin first."
                )
            return struct.unpack(fmt, data)[0]

        def arr():
            return np.frombuffer(j.stdout.read(4 * get(">i")), np.float32)

        log.write("time_ms,detection_ms,faces,center_x,center_y,width_px,strength,detected,passes,shape,front\n")
        styles = [get(">i") for _ in range(4)]  # eye, lip, blush, contour
        look = np.concatenate((arr(),arr()))
        while True:
            ok, im = cap.read()
            if not ok:
                break
            t = round(1000 * count / fps)
            if check_layer:
                recorded = cap.get(cv2.CAP_PROP_POS_MSEC)
                if np.isfinite(recorded) and round(recorded) > previous_ms:
                    t = round(recorded)
                previous_ms = t = max(t, previous_ms+1)
            graphics = screen_sample(im) if prefilter or captions else None
            if prefilter:
                rgba = graphics.copy()
                rgba[:, :, 3] = 255
                sample = cv2.cvtColor(rgba, cv2.COLOR_RGBA2BGR)
            else:
                sample = cv2.resize(im, (x, y))
                rgba = cv2.cvtColor(sample, cv2.COLOR_BGR2RGBA)
            update = t - last >= sample_ms
            j.stdin.write(struct.pack(">6i", w, h, t, x, y, 0 if update else -1))
            count_faces, passes = -1, 0
            if update:
                last = t
                j.stdin.flush()
                while (side := get(">i")) != 0:
                    if side > 0:
                        left, top = get(">i"), get(">i")
                        patch = sample[top : top + side, left : left + side]
                    else:
                        patch = sample
                    img = mp.Image(
                        image_format=mp.ImageFormat.SRGB,
                        data=cv2.cvtColor(patch, cv2.COLOR_BGR2RGB),
                    )
                    found = local.detect(img) if side > 0 else detector.detect_for_video(img, t)
                    faces = found.face_landmarks
                    passes += 1
                    j.stdin.write(struct.pack(">i", len(faces)))
                    for face in faces:
                        if len(face) != 478:
                            raise ValueError("Unexpected model")
                        j.stdin.write(
                            np.array([(p.x, p.y) for p in face], dtype=">f").tobytes()
                        )
                    j.stdin.flush()
                count_faces = get(">i")
            j.stdin.write(rgba.tobytes())
            if captions:
                j.stdin.write(graphics.tobytes())
            j.stdin.flush()
            if get(">?"):
                height = get(">f")
                parts = [arr() for _ in range(3)]
                eyes, pose, bounds, features, lids = arr(), arr(), arr(), arr(), arr()
                field = read_clearance(j.stdout) if captions else None
                if not track_only:
                    im = paint(im, look, height, parts, eyes, pose, bounds, features, lids, *styles, field=field)
                log.write(f"{t},{last},{len(pose)//16},{pose[0]},{pose[1]},{pose[4]},{pose[13]},{count_faces},{passes},{pose[6]},{pose[14]}\n")
            else:
                log.write(f"{t},{last},0,,,,0,{count_faces},{passes},0,0\n")
            if not track_only and not cv2.imwrite(str(dest / ("%06d.png" % count)), im):
                raise OSError("Cannot write frame")
            count += 1
        j.stdin.write(struct.pack(">i", 0))
        j.stdin.flush()
    if j.returncode:
        raise RuntimeError("JVM exited with error")
    print(count, "frames at", fps, "fps")
    cap.release()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("video", type=pathlib.Path)
    ap.add_argument("output_dir", type=pathlib.Path)
    ap.add_argument(
        "--preset", default="高级", choices=["高级", "童真", "经典", "原生", "冻龄", "幼态", "精致"]
    )
    ap.add_argument("--sample-ms", type=int, default=0, help="minimum time between accepted results")
    ap.add_argument("--lag-ms", type=int, default=0, help="extra result delay past the shared display frame (ms)")
    ap.add_argument("--track-only", action="store_true", help="skip rendering and PNG output")
    modes = ap.add_mutually_exclusive_group()
    modes.add_argument("--check-layer", action="store_true", help="report shared playback counts without PNGs")
    modes.add_argument("--shared", action="store_true", help="render stable shared playback")
    ap.add_argument("--captions", action="store_true", help="enable optional protection with --shared")
    ap.add_argument("--eye", choices=["none", "classic", "ice", "mocha", "manhwa"])
    ap.add_argument("--strength", type=int, help="eye strength from 0 to 100")
    options = {
        "lip": ["none", "coral", "grapefruit", "rose", "orange", "vintage"],
        "blush": ["none", "daily", "tangerine", "rose", "chic", "frost"],
        "contour": ["none", "natural", "sculpt", "glow", "vface", "youth"],
    }
    for slot, choices in options.items():
        ap.add_argument("--" + slot, choices=choices)
        ap.add_argument("--" + slot + "-strength", type=int, metavar="0..100")
    args = ap.parse_args()
    if args.captions and not args.shared:
        ap.error("--captions requires --shared")
    if not 0 <= args.lag_ms <= 500 or (args.lag_ms and not (args.shared or args.check_layer)):
        ap.error("--lag-ms requires shared playback and a value from 0 to 500")
    cosmetics = {}
    for slot in options:
        style = getattr(args, slot)
        value = getattr(args, slot + "_strength")
        if value is not None and (style is None or not 0 <= value <= 100):
            ap.error(f"--{slot}-strength requires --{slot} and a value from 0 to 100")
        if style is not None:
            cosmetics[slot] = (style, value)
    if args.strength is not None and (args.eye is None or not 0 <= args.strength <= 100):
        ap.error("--strength requires --eye and a value from 0 to 100")
    if args.sample_ms < 0:
        ap.error("--sample-ms must be nonnegative")
    run(args.video, args.output_dir, args.preset, args.sample_ms, args.track_only or args.check_layer,
        args.eye, args.strength, cosmetics, args.check_layer or args.shared, args.captions, args.lag_ms)
