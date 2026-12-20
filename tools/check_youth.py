"""Exercise the actual eye shader with synthetic inputs, no portrait required."""
import numpy as np
import replay

w, h = 256, 144
replay.allocate(w, h)
source = np.full((h, w, 3), 148, np.uint8)
# No skin or lip masks. Isolate the makeup on two 40px eyes.
parts = [np.empty(0, np.float32) for _ in range(3)]
features = np.float32([80, 54, 176, 54, 30, 0, 5, 0])
bounds = np.float32([0, 0, 1, 1])


def render(strength=.60, width=40, opening=.28, front=1, palette=2):
    look = np.zeros(32, np.float32)
    look[28], look[31] = strength, palette
    pose = np.float32([128, 54, 1, 0, 210, 112, 0, 0, 128, 86, 128, 111, 0, 1, front, 50])
    eyes = np.float32([80, 54, width, 1, 176, 54, width, 1])
    lids = np.float32([0, opening/2, 0, -opening/2] * 2)
    return replay.paint(source, look, 160, parts, eyes, pose, bounds, features, lids)


full = render()
assert np.array_equal(full, full[:, ::-1]), "outer tips should mirror each other"
assert not np.array_equal(full, render(palette=1)), "must differ from classic shadow"
for neutral in (render(0), render(opening=0), render(width=6), render(front=0)):
    assert np.array_equal(neutral, source)
dark = source.astype(float) - full
assert dark[44:54, 60:100].max() > 20, "missing upper liner"
assert dark[60:70, 60:100, 1].max() > 4, "missing lower tint"
assert np.all(dark[:28] == 0) and np.all(dark[80:] == 0)
assert np.all(dark[:, 112:144] == 0), "tint crossed the nose"
assert np.max(np.abs(source.astype(float) - render(.30) - dark/2)) <= 1
print("Youth eye makeup checks passed")
