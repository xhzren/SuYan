"""Check eye makeup, lip colours, blush and contour on synthetic inputs."""
import numpy as np
import replay

w, h = 256, 144
replay.allocate(w, h)
source = np.full((h, w, 3), 148, np.uint8)
# No skin or lip masks. Isolate the makeup on two 40px eyes.
parts = [np.empty(0, np.float32) for _ in range(3)]
features = np.float32([80, 54, 176, 54, 30, 0, 5, 0])
bounds = np.float32([0, 0, 1, 1])


def render(strength=.60, width=40, opening=.28, front=1, palette=2, index=28, eye=4, lip=0, blush=0, contour=0):
    look = np.zeros(32, np.float32)
    look[index], look[31] = strength, palette
    pose = np.float32([128, 54, 1, 0, 210, 112, 0, 0, 128, 86, 128, 111, 0, 1, front, 50])
    eyes = np.float32([80, 54, width, 1, 176, 54, width, 1])
    lids = np.float32([0, opening/2, 0, -opening/2] * 2)
    return replay.paint(source, look, 160, parts, eyes, pose, bounds, features, lids, eye, lip, blush, contour)


full = render()
assert np.array_equal(full, full[:, ::-1]), "outer tips should mirror each other"
assert not np.array_equal(full, render(eye=1)), "must differ from classic shadow"
for neutral in (render(0), render(opening=0), render(width=6), render(front=0)):
    assert np.array_equal(neutral, source)
dark = source.astype(float) - full
assert dark[44:54, 60:100].max() > 20, "missing upper liner"
assert dark[60:70, 60:100, 1].max() > 4, "missing lower tint"
assert np.all(dark[:28] == 0) and np.all(dark[80:] == 0)
assert np.all(dark[:, 112:144] == 0), "tint crossed the nose"
assert np.max(np.abs(source.astype(float) - render(.30) - dark/2)) <= 1
print("Youth eye makeup checks passed")

# Classic reuses the manhwa eye paint. Advanced uses a brown crease with
# the same aperture and angular limits but a different colour/shape.
assert np.array_equal(full, render(palette=4))
brown = render(eye=3)
assert not np.array_equal(full, brown)
assert np.array_equal(brown, brown[:, ::-1])
assert np.all(brown[42:54, 60:100, 0] <= brown[42:54, 60:100, 2])
for case in (dict(opening=0), dict(front=0), dict(width=6), dict(strength=0)):
    assert np.array_equal(render(eye=3, **case), source)

ice = render(eye=2)
assert np.max(ice[60:68, 60:100, 0]) > 155, "missing ice highlight"
assert np.array_equal(ice, ice[:, ::-1])
for case in (dict(opening=0), dict(front=0), dict(width=6)):
    assert np.array_equal(render(eye=2, **case), source)

# A constant colour and mask let us compare pigments and contour placement
# independently of the input portrait. The texture readback is BGR.
source[:] = [125, 148, 195]
parts[0] = np.float32([0, 0, 1, 1, 1, 2, 0, 1, 1, 1, 0, 2, 1, 1, 1])


def paint_only(palette, index):
    # Old recipe combinations, now passed independently of the base tone.
    lip, blush, contour = {1: (2, 1, 5), 2: (2, 0, 5), 3: (1, 0, 1),
                           4: (1, 1, 1), 5: (5, 4, 4)}[palette]
    return render(strength=1, palette=palette, index=index, lip=lip, blush=blush, contour=contour)


coral = paint_only(3, 26)
assert np.array_equal(coral, paint_only(4, 26))
assert not np.array_equal(coral, paint_only(2, 26))
assert paint_only(5, 26)[110, 128, 1] < coral[110, 128, 1] < source[110, 128, 1]
daily = paint_only(4, 27)
assert np.array_equal(daily, paint_only(1, 27))
assert not np.array_equal(daily, paint_only(5, 27))
natural = paint_only(3, 29)
assert np.array_equal(natural, paint_only(4, 29))
assert paint_only(5, 29)[117, 194, 1] < natural[117, 194, 1] < source[117, 194, 1]
print("Innocent, classic and advanced palette checks passed")

# Classic shadow needs the skin mask. Compare all styles with the same
# palette, eye position, strength and non-empty skin mask.
images = [render(eye=kind) for kind in range(5)]
assert np.array_equal(images[0], source)
for kind in (1, 2, 3, 4):
    assert np.array_equal(render(eye=kind, strength=0), source)
    assert all(not np.array_equal(images[kind], other) for other in images[:kind])
print("Independent eye styles passed")

# All channels use the same input and mask. A style can be disabled either
# with NONE or by taking its strength down to zero, including during a fade.
for slot, index in (("lip", 26), ("blush", 27), ("contour", 29)):
    images = []
    for code in range(6):
        settings = {slot: code, "index": index}
        full = render(strength=1, **settings)
        half = render(strength=.5, **settings)
        assert np.array_equal(render(strength=0, **settings), source)
        assert np.max(np.abs((full.astype(float) + source)/2 - half)) <= 1
        assert np.array_equal(full, render(strength=1, palette=0, **settings))
        assert all(not np.array_equal(full, prev) for prev in images)
        images.append(full)
    assert np.array_equal(images[0], source)
    if slot == "lip":
        assert images[4][110, 128, 0] < images[2][110, 128, 0]  # orange vs grapefruit
        assert images[5][110, 128, 1] < images[1][110, 128, 1]  # vintage vs coral
    elif slot == "blush":
        assert images[5][86, 128, 1] < images[1][86, 128, 1]  # nose
        assert images[5][139, 128, 1] < images[1][139, 128, 1]  # chin
        assert images[2][82, 191, 0] < images[3][82, 191, 0]
    else:
        assert images[2][55, 143, 1] < images[3][55, 143, 1]  # nose shadow
        assert images[3][78, 177, 1] > images[2][78, 177, 1]  # cheek light
    print(slot, "styles, masks and intensity passed")
