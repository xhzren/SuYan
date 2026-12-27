"""Prepare silent HD pose clips outside the repo and run both offline paths."""
import argparse
import csv
import json
from pathlib import Path
import subprocess as sp
import sys
import tempfile

import numpy as np

# Pexels video id, CDN variant, declared frame rate. The decoded size
# can differ from the variant (notably hand and express).
CLIPS = {
    "wind": (8370090, 2048, 25),
    "hair": (8381494, 1920, 25),
    "hand": (9465411, 1920, 25),
    "senior": (10251377, 2048, 25),
    "glasses": (8328507, 1920, 25),
    "turn": (6594703, 1920, 25),
    "down": (8555236, 2048, 25),
    "pair": (5252440, 1920, 30),
    "express": (5251981, 1920, 30),
    "profile": (7730407, 1920, 30),
    "street": (10545208, 2048, 25),
}


def prepare(name, dest):
    number, width, rate = CLIPS[name]
    url = f"https://videos.pexels.com/video-files/{number}/{number}-hd_{width}_1080_{rate}fps.mp4"
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
        source = Path(tmp) / "source.mp4"
        clip = Path(tmp) / dest.name
        sp.run(["curl", "-fsSL", "--proto", "=https", "--retry", "2", "--max-time", "120",
                url, "-o", source], check=True)
        sp.run(["ffmpeg", "-nostdin", "-v", "error", "-i", source, "-t", "7",
                "-map", "0:v:0", "-an", "-c:v", "copy", clip], check=True)
        info = json.loads(sp.check_output(["ffprobe", "-v", "error", "-show_entries",
            "stream=width,height,nb_frames,avg_frame_rate", "-of", "json", clip]))["streams"][0]
        if info["height"] < 720 or info["width"] < 1280:
            raise ValueError(f"Not HD: {name} {info}")
        print(name, info, flush=True)
        dest.hardlink_to(clip)


def reel(media, names, dest):
    # For continuous playback and seeking on a phone. Keep the native
    # material for separate tracking measurements, without rate conversion.
    inputs, filters = [], []
    for i, name in enumerate(names):
        inputs.extend(["-threads", "1", "-i", media / f"{name}.mp4"])
        filters.append(f"[{i}:v]trim=duration=7,setpts=PTS-STARTPTS,fps=30,"
                       "scale=1920:1080:force_original_aspect_ratio=decrease:force_divisible_by=2,"
                       f"pad=1920:1080:(ow-iw)/2:(oh-ih)/2,setsar=1,format=yuv420p[v{i}]")
    filters.append("".join(f"[v{i}]" for i in range(len(names))) +
                   f"concat=n={len(names)}:v=1:a=0[out]")
    sp.run(["ffmpeg", "-nostdin", "-v", "error", "-n", *inputs, "-filter_complex_threads", "2",
            "-filter_complex", ";".join(filters), "-map", "[out]", "-an", "-c:v", "libx264",
            "-threads", "3", "-preset", "veryfast", "-crf", "17", "-g", "30",
            "-movflags", "+faststart", dest], check=True)


def summary(log):
    with log.open() as f:
        rows = list(csv.DictReader(f))
    if not rows:
        raise ValueError(f"No frames in {log}")
    # Never bridge a cut, a no-face gap or a multi-person frame.
    jump = []
    for a, b in zip(rows, rows[1:]):
        if a["faces"] == b["faces"] == "1" and b["cut"] == "0":
            jump.append(100 * abs(float(b["width_px"]) / float(a["width_px"]) - 1))
    values = [round(v, 3) for v in np.percentile(jump, [95, 100])] if jump else ["", ""]
    skin = sum(int(r.get("skin_only", "0")) for r in rows)
    return [len(rows), sum(r["faces"] == "0" for r in rows) - skin, len(jump), *values, skin]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("media", type=Path, help="local directory with <name>.mp4")
    parser.add_argument("--clips", nargs="+", choices=CLIPS, default=list(CLIPS))
    parser.add_argument("--download", action="store_true", help="fetch missing clips from Pexels")
    parser.add_argument("--reel", type=Path, help="new local 1080p silent MP4 for device playback")
    parser.add_argument("--run", type=Path, help="new output directory for CSVs and logs")
    args = parser.parse_args()
    if not (args.download or args.reel or args.run):
        parser.error("choose --download, --reel or --run")
    for name in args.clips:
        path = args.media / f"{name}.mp4"
        if not path.is_file():
            if not args.download:
                parser.error(f"Missing {path}")
            prepare(name, path)
    if args.reel:
        reel(args.media, args.clips, args.reel)
    if not args.run:
        return
    args.run.mkdir(parents=True, exist_ok=False)
    with (args.run / "summary.csv").open("w", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(["mode", "clip", "frames", "original", "pairs", "p95_percent", "max_percent", "skin_only"])
        for mode, flags in [("player", ["--track-only"]),
                            ("hd", ["--check-layer", "--capture-filter", "--delay-one-frame"])]:
            for name in args.clips:
                dest = args.run / mode / name
                dest.parent.mkdir(exist_ok=True)
                with dest.with_suffix(".log").open("w") as log:
                    sp.run([sys.executable, Path(__file__).with_name("replay.py"), args.media / f"{name}.mp4",
                            dest, "--preset", "冻龄", "--sample-ms", "60", *flags],
                           stdout=log, stderr=sp.STDOUT, check=True)
                result = [mode, name, *summary(dest / "tracking.csv")]
                print(*result, flush=True)
                writer.writerow(result)
                file.flush()


if __name__ == "__main__":
    main()
