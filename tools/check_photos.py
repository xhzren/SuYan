"""Test still-image search on a photo or every Nth video frame, without saving images."""
import argparse
from collections import Counter
import os
from pathlib import Path
import struct
import subprocess
import cv2
import numpy as np
import mediapipe as mp
from mediapipe.tasks.python import vision

ROOT = Path(__file__).resolve().parents[1]


def check(frame, bridge, model):
    h, w = frame.shape[:2]
    scale = min(1, 1280 / max(w, h))
    if scale < 1:
        w, h = max(1, round(w * scale)), max(1, round(h * scale))
        frame = cv2.resize(frame, (w, h), interpolation=cv2.INTER_AREA)
    bridge.stdin.write(struct.pack(">ii", w, h))
    while True:
        bridge.stdin.flush()
        reply = bridge.stdout.readline().decode().strip()
        if not reply:
            raise RuntimeError("Run ./gradlew compileDebugKotlin first")
        if not reply.startswith("scan "):
            return reply
        x, y, width, height, angle = map(int, reply.split()[1:])
        crop = frame[y:y+height, x:x+width]
        pixels = cv2.cvtColor(np.rot90(crop, -angle // 90), cv2.COLOR_BGR2RGB)
        image = mp.Image(image_format=mp.ImageFormat.SRGB, data=pixels)
        faces = model.detect(image).face_landmarks
        bridge.stdin.write(struct.pack(">i", len(faces)))
        for face in faces:
            if len(face) < 468:
                raise ValueError("Unexpected landmark count")
            bridge.stdin.write(np.array([(p.x, p.y, p.z) for p in face[:468]], dtype=">f").tobytes())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", nargs="+", type=Path)
    parser.add_argument("--step", type=int, default=1)
    args = parser.parse_args()
    if args.step < 1:
        parser.error("--step must be positive")
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    lib = next(cache.glob("caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar"))
    cp = os.pathsep.join((str(ROOT / "app/build/tmp/kotlin-classes/debug"), str(lib)))
    command = ["java", "-cp", cp, str(ROOT / "tools/PhotoStream.java")]
    options = vision.FaceLandmarkerOptions(num_faces=2, base_options=mp.tasks.BaseOptions(
        model_asset_path=str(ROOT / "app/src/main/assets/face_landmarker.task")))
    cv2.setNumThreads(1)
    with vision.FaceLandmarker.create_from_options(options) as model, subprocess.Popen(
        command, stdin=subprocess.PIPE, stdout=subprocess.PIPE
    ) as bridge:
        for path in args.inputs:
            counts = Counter()
            cap = cv2.VideoCapture(str(path))
            try:
                index = -1
                while cap.grab():
                    index += 1
                    if index % args.step:
                        continue
                    ok, frame = cap.retrieve()
                    if not ok:
                        raise RuntimeError("Frame decode failed")
                    counts[check(frame, bridge, model)] += 1
            finally:
                cap.release()
            if not counts:
                raise ValueError(f"Cannot read {path}")
            print(path.name, sum(counts.values()), "frames,", sum(n for k, n in counts.items()
                  if k.startswith("pass ")), "passed", dict(counts), flush=True)
        bridge.stdin.write(struct.pack(">i", 0))
        bridge.stdin.flush()
    if bridge.returncode:
        raise RuntimeError("PhotoStream exited with error")


if __name__ == "__main__":
    main()
