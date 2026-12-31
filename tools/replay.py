"""Offline SDR video regression on Linux Mesa. No audio, no speed claims.
The Android decoder, asynchronous scheduler and screen output are intentionally
outside this test. MeshStream uses Kotlin code from the current Gradle build.
"""

import argparse, csv, os, pathlib, struct, subprocess
from contextlib import nullcontext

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
        v = sh.vertex(name)
        p = glCreateProgram()
        glAttachShader(p, sh.compile((folder / v).read_text(), True))
        glAttachShader(p, sh.compile(path.read_text(), False))
        glBindAttribLocation(p, 0, "aPos")
        if name in ("MASK_FRAG", "DEBUG"):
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
    global w, h, x, y, raw, out, tmp, aux, mean, ab, matte, coverage, horizontal, warm, warm_x, whiten_lut
    w, h = width, height
    r = min(1, 480 / max(w, h))
    x, y = max(4, int(w * r + 0.5)), max(4, int(h * r + 0.5))
    raw, out = Frame(w, h), Frame(w, h)
    tmp, aux, mean, ab = (Frame(x, y, True) for _ in range(4))
    scale = min(1., 36/min(x,y), 120/max(x,y))
    warm, warm_x = (Frame(max(1,int(x*scale+.5)), max(1,int(y*scale+.5))) for _ in range(2))
    whiten_lut = Frame(33 * 33, 33)
    draw(whiten_lut, "WHITEN_LUT")
    matte = Frame(x, y)
    coverage, horizontal = (Frame((x+1)//2, (y+1)//2) for _ in range(2))


def paint(im, look, height, parts, eyes, pose, bounds, features, lids, eye_style, lip_style, blush_style, contour_style,
          role_skin=None, role_scale=0.0, adaptive=None, enhance=895, skin_masks=(), occlusion=None,
          other_face=(0., 0., 0., 0., 0.), whiten_tone=0, complexion=None, lower_face=None):
    smooth, light, blush, slim, eye, nose, detail, lip = look[:8]
    raw.upload(im)
    dx = 1 / x
    dy = 1 / y
    step = max(0.35, min(48, max(4, height * 0.035)) * x / w / 6)
    draw(tmp, "DOWN_FRAG", Src=raw, Step=(dx / 3, dy / 3))
    if light > 0:
        draw(warm, "WHITEN_FIELD", Src=tmp, Step=(1/(3*warm.w), 1/(3*warm.h)))
        draw(warm_x, "BOX_FRAG", Tex=warm, Dir=(1/warm.w, 0))
        draw(warm, "BOX_FRAG", Tex=warm_x, Dir=(0, 1/warm.h))
    draw(aux, "BOX_FRAG", Tex=tmp, Dir=(step * dx, 0))
    draw(mean, "BOX_FRAG", Tex=aux, Dir=(0, step * dy))
    draw(tmp, "AB_FRAG", Mean=mean, Eps=0.0014 + 0.0050 * smooth * smooth)
    draw(aux, "BOX_FRAG", Tex=tmp, Dir=(step * dx, 0))
    draw(ab, "BOX_FRAG", Tex=aux, Dir=(0, step * dy))
    mask(matte, parts)
    first = skin_masks[0] if skin_masks else role_skin
    second = skin_masks[1] if len(skin_masks) > 1 else None
    second_eye = pose[16:20] if len(pose) >= 20 else np.zeros(4, np.float32)
    draw(coverage, "SKIN_SUPPORT", Mask=matte, First=first or matte, Second=second or matte,
         SrcSize=(w, h), Spans=((role_scale or features[7]) if first else 0., features[15] if second else 0.),
         Eyes=np.concatenate((pose[:4], second_eye)))
    step = height * .115 / 6
    draw(horizontal, "BOX_FRAG", Tex=coverage, Dir=(step/w, 0))
    draw(coverage, "BOX_FRAG", Tex=horizontal, Dir=(0, step/h))
    radius = max(2.8, min(22, height * 0.015))
    draw(tmp, "NEIGHBOURS", Src=raw, Radius=(radius / w, radius / h))
    if occlusion is None:
        occlusion = np.concatenate([getattr(mask, "occlusion", np.zeros(4, np.float32))
                                    for mask in (first, second)])
    if complexion is None:
        def hint(texture):
            return getattr(texture, "complexion", (0., 0.))
        complexion = hint(first) + hint(second)
    draw(
        out,
        "FINAL_FRAG",
        Src=raw,
        Mean=mean,
        AB=ab,
        Mask=matte,
        Fine=tmp,
        Support=coverage,
        Warm=warm,
        WhitenLut=whiten_lut,
        WhitenTone=whiten_tone,
        ChromaMix=0. if whiten_tone == 3 else .78,
        Complexion=tuple(complexion),
        RoleSkin=first if first is not None else matte,
        ExtraSkin=second if second is not None else matte,
        Skin=(features[7] if skin_masks else 0., float(bool(skin_masks) and first is not None),
              features[15] if second else 0., float(second is not None)),
        Role=(role_scale, 1.0 if role_skin is not None else 0.0),
        OtherFace=tuple(other_face[:4]), OtherWeight=float(other_face[4]),
        Occlusion=occlusion,
        Content=tuple(bounds),
        SrcSize=(w, h),
        OutTexel=(1 / w, 1 / h),
        Smooth=smooth,
        Whiten=light,
        VerifiedPatch=0,
        WhiteningOnly=int(light > 0 and np.count_nonzero(look[:30]) == 1),
        Ruddy=blush,
        Lip=lip,
        Sharpen=detail,
        Enhance=enhance if adaptive is not None else 0,
        Adaptive=adaptive if adaptive is not None else np.zeros(16,np.float32),
        LowerFace=lower_face if lower_face is not None else np.float32([0, 0, .40, 0] * 2),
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


def white_pass(im, strength, tone, complexion, bounds, other, valid=True, baseline=False):
    """Only the passes needed by uWhiteningOnly. All samples are from im."""
    if strength <= 0:
        return im
    raw.upload(im)
    draw(tmp, "DOWN_FRAG", Src=raw, Step=(1/(3*x), 1/(3*y)))
    draw(warm, "WHITEN_FIELD", Src=tmp, Step=(1/(3*warm.w), 1/(3*warm.h)))
    draw(warm_x, "BOX_FRAG", Tex=warm, Dir=(1/warm.w, 0))
    draw(warm, "BOX_FRAG", Tex=warm_x, Dir=(0, 1/warm.h))
    draw(out, "FINAL_FRAG", Src=raw, Warm=warm, WhitenLut=whiten_lut,
         WhitenTone=tone, ChromaMix=0. if baseline or tone == 3 else .78,
         Complexion=tuple(complexion), Content=tuple(bounds),
         OtherFace=tuple(other[:4]), OtherWeight=float(other[4]),
         SrcSize=(w, h), OutTexel=(1/w, 1/h), Whiten=float(strength), WhiteningOnly=1,
         FaceCount=int(valid), VerifiedPatch=int(not valid))
    return out.read()


def white_metrics(im, rendered, prior, stable):
    # Subtract the source first. Also measure the proportion of the entire
    # image whose correction jumped >=4 codes on nearly unchanged pixels.
    lift = cv2.transform(cv2.subtract(rendered, im), np.float32([[.114, .587, .299]]))
    area = 0.
    if stable is not None:
        jump = cv2.compare(cv2.absdiff(lift, prior), 4, cv2.CMP_GE)
        area = 100*cv2.countNonZero(cv2.bitwise_and(jump, stable))/lift.size
    return lift, float(lift.mean()), area


def analysis_image(im, capture_filter):
    # DECODE.frag samples at +/- a quarter of an analysis pixel along
    # each axis. At 4:1 this averages all 16 source pixels. A bilinear
    # half-step image approximates other ratios to 8-bit precision.
    if capture_filter and w > 2*x and h > 2*y:
        if w == 4*x and h == 4*y:
            return cv2.resize(im, (x, y), interpolation=cv2.INTER_AREA)
        taps = cv2.resize(im, (2*x, 2*y), interpolation=cv2.INTER_LINEAR)
        return cv2.resize(taps, (x, y), interpolation=cv2.INTER_AREA)
    return cv2.resize(im, (x, y))


WHITEN_TONES = ("natural", "cool", "pink", "legacy")


def complexion_hint(crop, mask):
    # Single-frame counterpart of Complexion.measure. The production
    # identity/time filter is exercised in WhiteningTest.
    area = np.s_[64:176:4, 76:180:4]
    b, g, r = np.moveaxis(crop[area].astype(np.float32) / 127.5 - 1, 2, 0)
    span = (r-b) * .5
    hue = (r-g) / np.maximum(2*span, .001)
    valid = ((span >= .055) & (span <= .5) & (r <= .99) & (g >= -.84)
             & (hue >= .25) & (hue <= 1.08))
    w = (np.maximum(mask[area].astype(np.float32)-153, 0)/102
         * np.clip((span-.055)/.095, 0, 1) * valid)
    total = w.sum()
    if total < 24:
        return 0., 0.
    avg = (hue*w).sum()/total
    variance = (hue*hue*w).sum()/total - avg*avg
    return float(avg), float(np.clip(1.25-variance*16, 0, 1)*np.clip((total-24)/156, 0, 1))


def face_skin(model, sample, pose, features, textures):
    """Synchronous oracle for the same 256px eye-aligned model crops.
    Uses displayed landmarks like the buffer. Live detection runs asynchronously.
    """
    masks = []
    for i in range(len(pose) // 16):
        cx, cy, ex, ey = pose[i*16:i*16+4]
        scale = features[8*i+7] / 256
        if scale <= 0:
            raise RuntimeError("Rebuild Kotlin classes for 0.12 first")
        # Same minimum outer-eye span as the unselected Android SkinWorker.
        if scale * 256 / 3.2 * np.hypot(ex*x/w, ey*y/h) < 18:
            masks.append(None)
            continue
        a, b = ex*scale, ey*scale
        m = np.float32([[a, -b, cx - 128*a + 104*b], [b, a, cy - 128*b - 104*a]])
        m[0] *= x/w
        m[1] *= y/h
        crop = cv2.warpAffine(sample, m, (256, 256), borderMode=cv2.BORDER_REPLICATE,
                              flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP)
        image = mp.Image(image_format=mp.ImageFormat.SRGB, data=cv2.cvtColor(crop, cv2.COLOR_BGR2RGB))
        result = model.segment(image)
        prob = result.confidence_masks[3].numpy_view().reshape(256, 256)
        # Synchronous target only. SkinMatteTest covers the Android clock,
        # worker cadence, fade and identity isolation separately.
        mask = np.uint8(prob*255+.5)
        skin = np.float32([mask[v-10:v+11:4, u-10:u+11:4].mean()/255
                           for u, v in [(98, 130), (158, 130), (128, 165), (128, 80)]])
        support = np.clip((skin.max()-.55)/.30, 0, 1)
        textures[i].occlusion = np.float32(.62*support*np.clip((.55-skin)/.45, 0, 1))
        textures[i].complexion = complexion_hint(crop, mask)
        textures[i].upload(cv2.cvtColor(mask, cv2.COLOR_GRAY2BGR))
        masks.append(textures[i])
    return masks


def run(path, dest, preset, sample_ms=0, track_only=False, eye=None, strength=None, cosmetics=None,
        check_layer=False, miss_cycle=None, delay_one_frame=False, capture_filter=False, skin=False, role_frames=None,
        whiten_only=None, source_pts=False, whiten_steps=None, whiten_tone=0, small_face_only=None, whiten_report=False):
    steps = {}
    if whiten_steps is not None:
        if whiten_only != 100 or track_only or check_layer:
            raise ValueError("Use --whiten-steps with --whiten-only 100 and rendering enabled")
        with whiten_steps.open(encoding="utf-8-sig") as table:
            for index, row in enumerate(csv.DictReader(table)):
                source, level = int(row["source_frame"]), int(row["level"])
                if int(row["reference_frame"]) != index or source < 0 or not 0 <= level <= 100:
                    raise ValueError("Expected sequential reference frames, nonnegative source frames and levels 0..100")
                steps.setdefault(source, []).append((index, level))
        if not steps:
            raise ValueError("Empty whitening sweep")
    root = pathlib.Path(__file__).resolve().parents[1]
    cache = pathlib.Path(
        os.environ.get("GRADLE_USER_HOME", pathlib.Path.home() / ".gradle")
    )
    lib = next(
        cache.glob(
            "caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar"
        )
    )
    cp = os.pathsep.join([os.environ.get("PLAN_CLASSES", str(root / "app/build/tmp/kotlin-classes/debug")), str(lib)])
    model_path = folder.parent / "yunet.onnx"
    ort = os.environ.get("LUMINA_ORT_JAR")
    if ort:
        cp += os.pathsep + ort
    if whiten_only is not None:
        if not 0 <= whiten_only <= 100 or eye is not None or cosmetics or strength is not None:
            raise ValueError("Use whitening alone at 0..100, without makeup")
        preset = f"whiten-only={whiten_only}"
    if small_face_only is not None:
        if not 0 <= small_face_only <= 100 or whiten_only is not None or eye or cosmetics or strength is not None:
            raise ValueError("Use small face alone at 0..100, without makeup")
        preset = f"small-face-only={small_face_only}"
    isolated = whiten_only is not None or small_face_only is not None
    args = ["java", "-cp", cp, str(root / "tools/MeshStream.java"), preset]
    white_replay = whiten_only is not None and not track_only
    if whiten_report and (not white_replay or whiten_steps):
        raise ValueError("Use --whiten-report with --whiten-only and without steps or tracking-only mode")
    if white_replay:
        args.insert(1, "-Dlumina.whiteReplay=true")
    if ort:
        args.insert(1, f"-Dlumina.distant={model_path}")
    if role_frames:
        if not ort or not 1 <= len(role_frames) <= 12 or min(role_frames) < 0:
            raise ValueError("Set LUMINA_ORT_JAR and supply 1–12 nonnegative role frame indices")
        args.insert(1, f"-Dlumina.sface={folder.parent / 'sface.onnx'}")
    proposal_detector = None
    if check_layer:
        args.insert(1, "-Dlumina.checkLayer=true")
    if delay_one_frame:
        args.insert(1, "-Dlumina.delayOneFrame=true")
    selections = dict(cosmetics or {})
    if eye is not None:
        selections["eye"] = (eye, strength)
    for slot, (style, value) in selections.items():
        args.extend([slot.upper(), style.upper(), "" if value is None else str(value)])
    cap = cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise ValueError("Cannot open input")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30
    times = None
    if source_pts:
        raw = subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "frame=best_effort_timestamp_time", "-of", "csv=p=0", str(path)], text=True)
        times = [round(1000*float(line.split(",")[0])) for line in raw.splitlines() if line.strip()]
        if not times or any(b <= a for a, b in zip(times, times[1:])):
            raise ValueError("Expected increasing presentation times at millisecond precision")
    allocate(
        int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    )
    limit = 2048 if track_only else 1920
    if max(w, h) > limit:
        raise ValueError(f"Use an SDR input with long edge <={limit}px")
    dest.mkdir(parents=True, exist_ok=False)
    if steps:
        (dest / "steps").mkdir()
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
    segmentation = nullcontext()
    if skin and not track_only:
        opts_skin = vision.ImageSegmenterOptions(base_options=mp.tasks.BaseOptions(
            model_asset_path=str(folder.parent / "selfie.tflite")))
        segmentation = vision.ImageSegmenter.create_from_options(opts_skin)
        textures = (Frame(256, 256), Frame(256, 256))
    count = 0
    last = -sample_ms
    with (
        segmentation as model,
        ((dest / "whitening.csv").open("w", newline="") if whiten_report else nullcontext()) as report,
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

        log.write("time_ms,detection_ms,faces,center_x,center_y,width_px,strength,detected,passes,shape,cut,second_x,second_y,skin_only\n")
        if report:
            writer = csv.writer(report)
            writer.writerow(["time_ms", "cut", "valid", "gain", "old_lift", "new_lift", "old_area_pct", "new_area_pct"])
            last_src = last_old = last_new = None
        styles = [get(">i") for _ in range(4)]  # eye, lip, blush, contour
        look = np.concatenate((arr(),arr()))
        if isolated:
            expected = np.zeros_like(look)
            if small_face_only is not None:
                expected[8] = small_face_only/100
            else:
                expected[1] = whiten_only/100
            if any(styles) or not np.array_equal(look, expected):
                raise RuntimeError("Single-control trial contains other effects")
        if role_frames:
            j.stdin.write(struct.pack(">i", len(role_frames)))
            for index in role_frames:
                cap.set(cv2.CAP_PROP_POS_FRAMES, index)
                ok, ref = cap.read()
                if not ok:
                    raise ValueError(f"Missing role frame {index}")
                faces = local.detect(mp.Image(image_format=mp.ImageFormat.SRGB,
                    data=cv2.cvtColor(ref, cv2.COLOR_BGR2RGB))).face_landmarks
                if len(faces) != 1:
                    raise ValueError(f"Expected one face in role frame {index}")
                j.stdin.write(struct.pack(">ii", w, h))
                j.stdin.write(np.array([(p.x, p.y, p.z) for p in faces[0][:468]], dtype=">f").tobytes())
                j.stdin.write(cv2.cvtColor(ref, cv2.COLOR_BGR2RGBA).tobytes())
            cap.set(cv2.CAP_PROP_POS_FRAMES, 0)
            j.stdin.flush()
        while True:
            ok, im = cap.read()
            if not ok:
                break
            t = times[count] - times[0] if times is not None else round(1000 * count / fps)
            sample = analysis_image(im, capture_filter)
            update = t - last >= sample_ms
            miss = miss_cycle and count % miss_cycle[0] >= miss_cycle[0] - miss_cycle[1]
            request = (1 if miss else 0) if update else (-2 if miss else -1)
            j.stdin.write(struct.pack(">6i", w, h, t, x, y, request))
            j.stdin.write(cv2.cvtColor(sample, cv2.COLOR_BGR2RGBA).tobytes())
            j.stdin.flush()
            cut = get(">?")
            update = update or cut
            detection_ms = (-1 if cut else last) if delay_one_frame and count else (t if update else last)
            count_faces, passes = -1, 0
            if update:
                last = t
                j.stdin.flush()
                while (side := get(">i")) != 0:
                    if side == -3:
                        # Optional fallback for machines without the desktop ORT jar.
                        if proposal_detector is None:
                            proposal_detector = cv2.FaceDetectorYN.create(str(model_path), "", (x, y), .50, .3, 40)
                        boxes = proposal_detector.detect(sample)[1]
                        if boxes is None:
                            boxes = []
                        j.stdin.write(struct.pack(">i", len(boxes)))
                        for box in boxes:
                            bx, by, bw, bh = box[:4]
                            j.stdin.write(struct.pack(">15f", bx+bw/2, by+bh/2, bw, bh, box[-1], *box[4:14]))
                        j.stdin.flush()
                        continue
                    if side > 0:
                        left, top = get(">i"), get(">i")
                        turn, mirror, profile = get(">i"), get(">?"), get(">?")
                        right, bottom = left + side, top + side
                        patch = sample[max(0,top):bottom, max(0,left):right]
                        if left < 0 or top < 0 or right > x or bottom > y:
                            patch = cv2.copyMakeBorder(
                                patch, max(0,-top), max(0,bottom-y),
                                max(0,-left), max(0,right-x),
                                cv2.BORDER_REFLECT if mirror else cv2.BORDER_REPLICATE,
                            )
                        if profile:
                            patch = np.repeat(patch[:, side//4:3*side//4], 2, axis=1)
                        if turn:
                            patch = np.rot90(patch, turn)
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
            j.stdin.flush()
            valid = get(">?")
            source_im = im
            masks = ()
            other = np.zeros(5, np.float32)
            if valid:
                height = get(">f")
                parts = [arr() for _ in range(3)]
                eyes, pose, bounds, features, lids, adaptive = arr(), arr(), arr(), arr(), arr(), arr()
                lower_face = arr()
                if role_frames:
                    other = arr()
                skin_only = int(pose[15] < 0)
                if not track_only:
                    masks = face_skin(model, sample, pose, features, textures) if skin and not skin_only else ()
                    if not white_replay:
                        im = paint(im, look, height, parts, eyes, pose, bounds, features, lids, *styles,
                                   adaptive=adaptive, skin_masks=masks, other_face=other, whiten_tone=whiten_tone,
                                   enhance=0 if isolated else 895, lower_face=lower_face,
                                   role_scale=features[7] if role_frames else 0.,
                                   role_skin=masks[0] if role_frames and masks else None)
                second = f"{pose[16]},{pose[17]}" if len(pose) > 16 else ","
                log.write(f"{t},{detection_ms},{len(pose)//16-skin_only},{pose[0]},{pose[1]},{pose[4]},{pose[13]},{count_faces},{passes},{pose[6]},{int(cut)},{second},{skin_only}\n")
            else:
                log.write(f"{t},{detection_ms},0,,,,0,{count_faces},{passes},0,{int(cut)},,,0\n")
            if white_replay:
                for i in range(2):
                    hint = getattr(masks[i], "complexion", None) if i < len(masks) else None
                    j.stdin.write(struct.pack(">ff", *(hint or (0., -1.))))
                j.stdin.flush()
                response = arr()
                if not valid:
                    bounds = arr()
                gain = float(response[4])
                im = white_pass(source_im, look[1]*gain, whiten_tone, response[5:], bounds, other, valid)
                if report:
                    before = white_pass(source_im, look[1] if valid else 0., whiten_tone, response[:4], bounds, other, baseline=True)
                    stable = None if cut or last_src is None else cv2.inRange(
                        cv2.absdiff(source_im, last_src), (0, 0, 0), (2, 2, 2))
                    last_old, a, old_area = white_metrics(source_im, before, last_old, stable)
                    last_new, b, new_area = white_metrics(source_im, im, last_new, stable)
                    writer.writerow([t, int(cut), int(valid), gain, a, b, old_area, new_area])
                    last_src = source_im
                for ref_index, level in steps.pop(count, ()):
                    result = im if level == 100 else white_pass(
                        source_im, level/100*gain, whiten_tone, response[5:], bounds, other, valid)
                    if not cv2.imwrite(str(dest / "steps" / f"{ref_index:06d}.png"), result):
                        raise OSError("Cannot write whitening step")
            if not track_only and not report and not cv2.imwrite(str(dest / ("%06d.png" % count)), im):
                raise OSError("Cannot write frame")
            count += 1
        j.stdin.write(struct.pack(">i", 0))
        j.stdin.flush()
    if j.returncode:
        raise RuntimeError("JVM exited with error")
    if steps:
        raise ValueError(f"Missing source frames starting at {min(steps)}")
    if times is not None and count != len(times):
        raise ValueError("Decoded frame count differs from ffprobe")
    print(count, "frames at", fps, "fps")
    cap.release()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("video", type=pathlib.Path)
    ap.add_argument("output_dir", type=pathlib.Path)
    looks = ap.add_mutually_exclusive_group()
    looks.add_argument(
        "--preset", choices=["高级", "童真", "经典", "原生", "冻龄", "幼态", "精致"]
    )
    looks.add_argument("--whiten-only", type=int, metavar="0..100", help="neutral palette, all other sliders and enhancements off")
    looks.add_argument("--small-face-only", type=int, metavar="0..100", help="isolate the small-face deformation")
    ap.add_argument("--whiten-tone", choices=WHITEN_TONES, default="natural")
    ap.add_argument("--whiten-report", action="store_true", help="compare temporal whitening to the old gate, write CSV instead of frames")
    ap.add_argument("--whiten-steps", type=pathlib.Path, help="render the levels in a reviewed whitening_sweep CSV")
    ap.add_argument("--source-pts", action="store_true", help="drive variable-rate replay with ffprobe timestamps")
    ap.add_argument("--sample-ms", type=int, default=0, help="minimum time between accepted results")
    ap.add_argument("--role-frames", type=int, nargs="+", help="enroll this video’s frame indices in memory with SFace")
    ap.add_argument("--skin", action="store_true", help="run synchronous AI face-skin masks when rendering")
    ap.add_argument("--track-only", action="store_true", help="skip rendering and PNG output")
    ap.add_argument("--check-layer", action="store_true", help="report full-frame beauty and original counts without PNGs")
    ap.add_argument("--capture-filter", action="store_true",
                    help="approximate the HD screen capture analysis prefilter on decoded RGB")
    ap.add_argument("--miss-cycle", type=int, nargs=2, metavar=("PERIOD", "EMPTY"),
                    help="inject empty detections in the last EMPTY frames of each PERIOD")
    ap.add_argument("--delay-one-frame", action="store_true",
                    help="use results available one frame earlier after initial lock")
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
    if args.miss_cycle and not (0 < args.miss_cycle[1] < args.miss_cycle[0]):
        ap.error("--miss-cycle expects PERIOD > EMPTY > 0")
    if (args.miss_cycle or args.delay_one_frame) and not args.check_layer:
        ap.error("use --check-layer with simulated misses or delay")
    if args.whiten_only is not None and (args.eye or cosmetics or not 0 <= args.whiten_only <= 100):
        ap.error("--whiten-only expects 0..100 without makeup")
    if args.small_face_only is not None and (args.eye or cosmetics or not 0 <= args.small_face_only <= 100):
        ap.error("--small-face-only expects 0..100 without makeup")
    run(args.video, args.output_dir, args.preset or "高级", args.sample_ms, args.track_only or (args.check_layer and not args.whiten_report),
        args.eye, args.strength, cosmetics, args.check_layer, args.miss_cycle, args.delay_one_frame, args.capture_filter, args.skin, args.role_frames,
        args.whiten_only, args.source_pts, args.whiten_steps, WHITEN_TONES.index(args.whiten_tone), args.small_face_only, args.whiten_report)
