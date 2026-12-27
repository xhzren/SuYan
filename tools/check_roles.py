"""Exercise Kotlin video sampling/quality/selection with the bundled models, without saving images."""
import argparse
import math
import os
from pathlib import Path
import struct
import subprocess

import cv2
import mediapipe as mp
from mediapipe.tasks.python import vision
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"


def check(path, bridge, model, net, photo):
    cap = cv2.VideoCapture(str(path))
    try:
        count, fps = int(cap.get(cv2.CAP_PROP_FRAME_COUNT)), cap.get(cv2.CAP_PROP_FPS)
        if photo:
            count, fps = 1, 1
        if count < 1 or fps <= 0:
            raise ValueError(f"Cannot open {path}")
        send, read = bridge.stdin.write, bridge.stdout.read
        send(struct.pack(">q", 1 if photo else round(1000*count/fps)))
        bridge.stdin.flush()
        start, end, n = struct.unpack(">qqi", read(20))
        # CFR desktop fixture equivalent of resolving a sample in [start, end).
        low, high = math.ceil(start*fps/1000), min(count-1, math.ceil(end*fps/1000)-1)
        seen = set()
        times = struct.unpack(f">{n}q", read(n*8))
        single = multiple = retries = recovered = 0
        for ms in times:
            idx = max(low, min(high, round(ms*fps/1000)))
            if idx in seen or low > high:
                send(struct.pack(">q", -1))
                continue
            seen.add(idx)
            send(struct.pack(">q", round(1000*idx/fps)))
            if photo:
                frame = cv2.imread(str(path))
                ok = frame is not None
            else:
                cap.set(cv2.CAP_PROP_POS_FRAMES, idx)
                ok, frame = cap.read()
            if not ok:
                raise ValueError(f"Frame at {ms}ms not readable")
            ratio = min(1, (1280 if photo else 960)/max(frame.shape[:2]))
            if ratio < 1:
                frame = cv2.resize(frame, None, fx=ratio, fy=ratio, interpolation=cv2.INTER_AREA)
            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            send(struct.pack(">ii", rgb.shape[1], rgb.shape[0]))
            bridge.stdin.flush()
            initial = count_faces = 0
            while True:
                angle, = struct.unpack(">i", read(4))
                if angle in (1000, 1001):
                    break
                if angle not in (0, -90, 90, 180):
                    raise ValueError("Unexpected detector orientation")
                rotated = angle != 0
                retries += rotated
                view = np.ascontiguousarray(np.rot90(rgb, -angle//90)) if rotated else rgb
                faces = model.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=view)).face_landmarks
                count_faces = len(faces)
                if not rotated:
                    initial = count_faces
                send(struct.pack(">i", count_faces))
                for face in faces:
                    send(np.asarray([(p.x, p.y, p.z) for p in face[:468]], dtype=">f").tobytes())
                bridge.stdin.flush()
            multiple += count_faces > 1
            single += angle == 1001
            if angle == 1000:
                continue
            recovered += initial == 0
            send(cv2.cvtColor(rgb, cv2.COLOR_RGB2RGBA).tobytes())
            bridge.stdin.flush()
            if read(1) == b"\x01":
                crop = np.frombuffer(read(3*112*112*4), dtype="<f").reshape(1, 3, 112, 112)
                net.setInput(crop)
                vec = net.forward().ravel()
                send((vec/np.linalg.norm(vec)).astype(">f").tobytes())
        bridge.stdin.flush()
        print(f"{path.name}: requested={n}, sampled={len(seen)}, single={single}, multiple={multiple}, retries={retries}, recovered={recovered}", flush=True)
    finally:
        cap.release()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pair", action="store_true")
    parser.add_argument("--range", nargs=2, metavar=("START", "END"))
    parser.add_argument("--depth", choices=["quick", "normal", "fine"], default="quick")
    parser.add_argument("paths", type=Path, nargs="+")
    args = parser.parse_args()
    photos, paths = args.pair, args.paths
    if photos and (len(paths)!=2 or args.range or args.depth != "quick"):
        parser.error("--pair expects only two photos")
    cv2.setNumThreads(2)
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))
    lib = next(cache.glob("caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar"))
    cp = os.pathsep.join((str(ROOT/"app/build/tmp/kotlin-classes/debug"), str(lib)))
    command = ["java", "-Ddepth="+args.depth.upper()]
    if args.range:
        command.extend(["-Dstart="+args.range[0], "-Dend="+args.range[1]])
    command.extend(["-cp", cp, str(ROOT/"tools/VideoStream.java")])
    if photos:
        command.append("--pair")
    command.extend(str(s) for s in paths)
    net = cv2.dnn.readNetFromONNX(str(ASSETS/"sface.onnx"))
    options = vision.FaceLandmarkerOptions(num_faces=2, base_options=mp.tasks.BaseOptions(
        model_asset_path=str(ASSETS/"face_landmarker.task")))
    with vision.FaceLandmarker.create_from_options(options) as detector, subprocess.Popen(
        command, stdin=subprocess.PIPE, stdout=subprocess.PIPE
    ) as process:
        for path in paths:
            check(path, process, detector, net, photos)
    if process.returncode:
        raise SystemExit("VideoStream failed")
