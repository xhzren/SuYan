"""Build silent v0.14 motion fixtures from local public samples. See DEVELOPMENT.md."""
import argparse
import csv
from pathlib import Path
from subprocess import run


def generate(root):
    def clip(name, source, start, duration, graph):
        run(["ffmpeg", "-v", "error", "-nostdin", "-n", "-ss", str(start),
             "-i", str(root / source), "-an", "-vf", f"trim=duration={duration},{graph}",
             "-threads", "2", "-crf", "16", "-pix_fmt", "yuv420p", str(root / f"{name}.mp4")],
            check=True)

    # Preserve real turns and nods but double their speed without interpolation.
    clip("nod", "head.avi", 13.6, 11, "setpts=0.5*PTS,fps=30")
    clip("side", "nod.mp4", 0, 5.5, "transpose=cclock")
    clip("book", "hide.webm", 2, 19, "fps=25")
    clip("group", "two.avi", 13, 6, "fps=30")
    # Move the crop edge through the nose, keeping at least half a face.
    clip("edge", "d9.mp4", 3, 7, "crop=256:464:'128+125*sin(t*3.2)':8,fps=30")
    cases = ["d0", "d13", "d18", "nod", "side", "d9"]
    inputs = [value for name in cases for value in ("-i", str(root / f"{name}.mp4"))]
    chains = [f"[{i}:v]trim=duration=1.6,setpts=PTS-STARTPTS,fps=25,"
              f"scale=420:420:force_original_aspect_ratio=decrease,pad=420:420:(ow-iw)/2:(oh-ih)/2,"
              f"setsar=1[v{i}]" for i in range(len(cases))]
    chains.append("".join(f"[v{i}]" for i in range(len(cases))) + f"concat=n={len(cases)}:v=1:a=0")
    run(["ffmpeg", "-v", "error", "-nostdin", "-n", *inputs, "-filter_complex", ";".join(chains),
         "-an", "-threads", "2", "-crf", "16", "-pix_fmt", "yuv420p", str(root / "cuts.mp4")],
        check=True)


def report(output):
    # The group has three people. Only two meshes are supported, so
    # changes of the primary subject are not a single-person width test.
    print("case frames blank double peak_width_pct peak_strength_step cuts")
    failed = []
    lengths = {"d0": 78, "d13": 352, "d18": 216, "d9": 587, "nod": 165, "side": 165,
               "book": 475, "edge": 210, "miss": 216, "group": 180, "cuts": 240}
    for case, count in lengths.items():
        with (output / case / "tracking.csv").open(encoding="utf-8") as stream:
            rows = list(csv.DictReader(stream))
        if len(rows) != count:
            raise ValueError(f"{case}: expected {count} frames, got {len(rows)}")
        cuts = [i for i, r in enumerate(rows) if int(r["cut"])]
        blank = [i for i, r in enumerate(rows) if int(r["faces"]) == 0]
        double = sum(int(r["faces"]) == 2 for r in rows)
        widths, strengths = [], []
        for a, b in zip(rows, rows[1:]):
            if int(b["cut"]):
                continue
            if a["width_px"] and b["width_px"]:
                widths.append(abs(float(b["width_px"]) / float(a["width_px"]) - 1))
            strengths.append(abs(float(b["strength"]) - float(a["strength"])))
        peak = max(widths, default=0)
        strength = max(strengths, default=0)
        print(case, len(rows), len(blank), double, f"{peak*100:.2f}", f"{strength:.4f}", cuts)
        expected = [40, 80, 120, 160, 200] if case == "cuts" else []
        if cuts != expected or blank != expected:
            failed.append(f"{case}: unexpected cut or missing mesh")
        if case == "group":
            if not double:
                failed.append("group: no two-face frames")
        elif double or peak > .05:
            failed.append(f"{case}: duplicate mesh or width jump above 5%")
        if case == "miss" and (strength > .35 or not any(r["detected"] == "0" for r in rows)):
            failed.append("miss: untested gap or abrupt fade")
    if failed:
        raise SystemExit("\n".join(failed))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--check", action="store_true", help="check an existing directory of replay results")
    args = parser.parse_args()
    if args.check:
        report(args.directory)
    else:
        generate(args.directory)
