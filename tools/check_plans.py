"""Evaluate one style on reference frames and three adjacent frames of a single-person CFR clip."""
import argparse
import os
from pathlib import Path
import struct
import subprocess

import cv2
import mediapipe as mp
from mediapipe.tasks.python import vision
import numpy as np
import replay

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"


def run(path, indices, center, style):
    cap = cv2.VideoCapture(str(path))
    fps = cap.get(cv2.CAP_PROP_FPS)
    if fps < 8 or center < 1 or len(indices) not in range(1, 4):
        raise ValueError("Use 1–3 reference frames, fps >= 8 and a center with two neighbors")
    frames = []
    for i in indices + [center-1, center, center+1]:
        cap.set(cv2.CAP_PROP_POS_FRAMES, i)
        ok, im = cap.read()
        if not ok:
            raise ValueError(f"Cannot read frame {i}")
        scale = min(1, 480/max(im.shape[:2]))
        frames.append(cv2.resize(im, None, fx=scale, fy=scale))
    cap.release()
    h, w = frames[0].shape[:2]
    replay.allocate(w, h)
    textures = [replay.Frame(256, 256) for _ in frames]
    net = cv2.dnn.readNetFromONNX(str(ASSETS/"sface.onnx"))
    opts = vision.FaceLandmarkerOptions(num_faces=2, base_options=mp.tasks.BaseOptions(
        model_asset_path=str(ASSETS/"face_landmarker.task")))
    seg = vision.ImageSegmenterOptions(base_options=mp.tasks.BaseOptions(
        model_asset_path=str(ASSETS/"selfie.tflite")))
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))
    lib = next(cache.glob("caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar"))
    classes = os.environ.get("PLAN_CLASSES", str(ROOT/"app/build/tmp/kotlin-classes/debug"))
    cmd = ["java", "-cp", os.pathsep.join([classes, str(lib)]), str(ROOT/"tools/PlanStream.java"), style]
    with (
        vision.FaceLandmarker.create_from_options(opts) as detector,
        vision.ImageSegmenter.create_from_options(seg) as model,
        subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as j,
    ):
        write, read = j.stdin.write, j.stdout.read

        def get(fmt):
            return struct.unpack(fmt, read(struct.calcsize(fmt)))

        def array():
            size, = get(">i")
            return np.frombuffer(read(size*4), dtype="<f")

        def infer(im):
            write(cv2.cvtColor(im, cv2.COLOR_BGR2RGBA).tobytes())
            j.stdin.flush()
            crop = np.frombuffer(read(112*112*12), dtype="<f").reshape(1, 3, 112, 112)
            net.setInput(crop)
            vec = net.forward().ravel()
            write((vec/np.linalg.norm(vec)).astype(">f").tobytes())
            j.stdin.flush()

        write(struct.pack(">4i", w, h, len(frames), round(1000/fps)))
        for im in frames:
            image = mp.Image(image_format=mp.ImageFormat.SRGB, data=cv2.cvtColor(im, cv2.COLOR_BGR2RGB))
            faces = detector.detect(image).face_landmarks
            if len(faces) != 1:
                raise ValueError("Each tested frame must have one visible face")
            write(np.asarray([(p.x, p.y, p.z) for p in faces[0][:468]], dtype=">f").tobytes())
            infer(im)
        masks = []
        while True:
            eye, = get(">i")
            if eye == -1:
                break
            styles = (eye, *get(">3i"))
            look = np.concatenate([array(), array()])
            for i, im in enumerate(frames):
                height, = get(">f")
                parts = [array() for _ in range(3)]
                eyes, pose, bounds, features, lids, adaptive = [array() for _ in range(6)]
                if len(masks) <= i:
                    masks.append(replay.face_skin(model, im, pose, features, [textures[i]]))
                result = replay.paint(im, look, height, parts, eyes, pose, bounds, features, lids,
                                      *styles, role_skin=masks[i][0], role_scale=features[7],
                                      adaptive=adaptive, skin_masks=masks[i])
                infer(result)
    if j.returncode:
        raise SystemExit("PlanStream failed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("--refs", nargs="+", type=int, required=True)
    parser.add_argument("--center", type=int, required=True)
    parser.add_argument("--style", default="CAMERA")
    args = parser.parse_args()
    cv2.setNumThreads(2)
    run(args.video, args.refs, args.center, args.style)
