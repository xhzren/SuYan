"""Keep forehead colour independent of hair, role geometry and the AI mask."""
import numpy as np
import replay

w, h = 256, 256
replay.allocate(w, h)
image = np.full((h, w, 3), [110, 142, 185], np.uint8)
image[:50] = [36, 38, 39]
image[69:72, 126:129] = [87, 106, 163]
empty = np.empty(0, np.float32)
parts = [np.float32([0, 0, 1, 1, 0, 2, 0, 1, 1, 0, 0, 2, 1, 1, 0]), empty, empty]
eyes = np.float32([92, 146, 28, 1, 164, 146, 28, 1])
pose = np.float32([128, 146, 1, 0, 185, 99, 0, 0, 128, 178, 128, 206, 0, 1, 1, 40])
features = np.float32([92, 146, 164, 146, 30, 0, 5, 256])
white, black = replay.Frame(w, h), replay.Frame(w, h)
white.upload(np.full_like(image, 255))
black.upload(np.zeros_like(image))


def render(role, ai, smooth=.8, light=.8, covered=True):
    look = np.zeros(32, np.float32)
    look[:2] = smooth, light
    args = dict(role_scale=256, role_skin=ai) if role else dict(skin_masks=(ai,))
    return replay.paint(image, look, 185, parts if covered else [empty]*3, eyes, pose,
                        np.float32([0, 0, 1, 1]), features, np.zeros(8, np.float32),
                        0, 0, 0, 0, adaptive=np.zeros(8, np.float32), **args)


# The band includes y < -0.82, previously discarded before skin sampling.
for selected in (False, True):
    for matte in (white, None):
        result = render(selected, matte)
        assert (result[61:66, 118:138].astype(int) - image[61:66, 118:138]).mean() > 5
        assert np.array_equal(result[39:48, 110:146], image[39:48, 110:146])
        assert render(selected, matte, light=0)[70, 127, 1] > image[70, 127, 1]
        assert np.array_equal(render(selected, matte, 0, 0), image)
        # Smoothing remains local. Only the unrestricted colour curve can
        # cross an empty mesh or a fully occluded segmentation.
        expected = image if selected else render(False, None, smooth=0)
        assert np.array_equal(render(selected, matte, covered=False)[:125], expected[:125])
        assert np.array_equal(render(selected, matte, light=0, covered=False)[:125], image[:125])
    assert np.array_equal(render(selected, black)[60:90, 108:148], expected[60:90, 108:148])
print("Upper forehead, hair, empty masks, role and zero-strength checks passed")

# A few dark pixels at this scale can represent a frame of glasses.
# Even with a filled eye mask the rim must survive, while the nearby
# uniformly coloured skin responds to the same smoothing/whitening look.
image[:] = [112, 146, 190]
image[139:141, 125:131] = [57, 74, 99]
pose[4:6] = 15, 15
pose[8:12] = 128, 151, 128, 157
eyes[:] = [124, 146, 3, 1, 132, 146, 3, 1]
tiny = render(False, None)
diff = np.abs(tiny.astype(int)-image)
assert diff[139:141, 125:131].max() <= 7, "lost dark rim on distant face"
assert diff[135:137, 125:131].mean() > 7, "distant skin not treated"
print("Distant skin and fine contrasting lines passed")

# At 27 analysis pixels the taper keeps more smoothing. The high-contrast
# detail should still change substantially less than the nearby skin.
pose[4:6] = 27, 23
pose[8:12] = 128, 153, 128, 161
eyes[:] = [121, 146, 5, 1, 135, 146, 5, 1]
diff = np.abs(render(False, None).astype(int)-image)
assert diff[139:141, 125:131].mean() < .8*diff[135:137, 125:131].mean()
print("Intermediate-distance contrast taper passed")
