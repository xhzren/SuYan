"""Build and check the v0.14.1 distant-face fixtures described in DEVELOPMENT.md."""
import argparse
import csv
from pathlib import Path
from statistics import median
from subprocess import run


def generate(folder):
    def clip(name, *sources):
        run(["ffmpeg", "-v", "error", "-nostdin", "-n", *sources, "-an", "-threads", "2",
             "-crf", "16", str(folder / f"{name}.mp4")], check=True)

    squat = str(folder / "squat.mp4")
    clip("wide", "-i", squat, "-vf", "scale=404:720,pad=1280:720:438:0:0x828389")
    clip("right", "-i", squat, "-vf", "scale=304:540,pad=1280:720:804:30:0x828389")
    clip("duo", "-i", squat, "-i", str(folder / "pose.mp4"), "-filter_complex",
         "[0:v]scale=404:720,setsar=1,fps=25[a];[1:v]fps=25,scale=720:720[b];[a][b]hstack=shortest=1")
    clip("walk", "-i", str(folder / "walk.avi"), "-vf", "fps=25")
    clip("pattern", "-f", "lavfi", "-i", "testsrc2=size=960x540:rate=25:duration=2")


def check(folder):
    failures = []
    # The full-body subjects remain in known regions of these fixtures.
    # Only mesh availability, location and temporal consistency are measured.
    cases = {
        "squat": (65, (270, 450, 145, 550)),
        "wide": (65, (575, 704, 76, 320)),
        "right": (65, (913, 1006, 80, 252)),
        "pose": (120, (220, 360, 120, 305)),
        "duo": (100, None), "walk": (103, None), "pattern": (50, None),
    }
    print("case frames direct visible double median_width_px peak_width_pct")
    for name, (count, region) in cases.items():
        with (folder / name / "tracking.csv").open(encoding="utf-8") as stream:
            rows = list(csv.DictReader(stream))
        if len(rows) != count:
            raise ValueError(f"{name}: expected {count} frames, got {len(rows)}")
        direct = sum(int(r["detected"]) > 0 for r in rows)
        visible = [r for r in rows if int(r["faces"]) > 0]
        double = sum(int(r["faces"]) == 2 for r in visible)
        width = median(float(r["width_px"]) for r in visible) if visible else 0.
        peak = max((abs(float(b["width_px"])/float(a["width_px"])-1)
                    for a, b in zip(rows, rows[1:]) if a["width_px"] and b["width_px"]), default=0.)
        print(name, count, direct, len(visible), double, f"{width:.1f}", f"{peak*100:.2f}" if region else "-")
        if region:
            if any(float(r["strength"]) < .70 for r in visible):
                failures.append(f"{name}: weak track")
            x0, x1, y0, y1 = region
            if any(not (x0 <= float(r["center_x"]) <= x1 and y0 <= float(r["center_y"]) <= y1)
                   for r in visible):
                failures.append(f"{name}: unexpected position")
            if double or len(visible) < .96*count or peak > .10:
                failures.append(f"{name}: duplicate, missing face or large scale jump")
        elif name == "duo":
            for r in visible:
                if r["faces"] == "2":
                    a, b = sorted((float(r["center_x"]), float(r["second_x"])))
                    if not (130 < a < 280 and 625 < b < 875):
                        failures.append(f"duo: both tracks on same side at {r['time_ms']} ms")
                        break
            if double < 60 or len(visible) < 95:
                failures.append("duo: too few simultaneous subjects")
        elif visible or direct:
            failures.append(f"{name}: unexpected detection")
    if failures:
        raise SystemExit("\n".join(failures))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    (check if args.check else generate)(args.directory)
