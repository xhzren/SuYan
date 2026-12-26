"""Fit the optional 2x luminance residual net using synthetic edges only.

OPENBLAS_NUM_THREADS=1 python3 tools/train_detail.py
Print GLSL for PRESENT.frag. No downloaded weights or portrait data.
"""
import numpy as np

rng = np.random.default_rng(412)


def samples(n):
    # Paired high/low samples at one 2x subpixel phase, with randomized edge orientation.
    y, x = np.mgrid[:8, :8] - 3.5
    theta = rng.uniform(-np.pi, np.pi, (n, 1, 1))
    r = x * np.cos(theta) + y * np.sin(theta)
    r += rng.uniform(-1.8, 1.8, (n, 1, 1))
    span = rng.uniform(.28, 2.4, (n, 1, 1))
    sharp = rng.uniform(.05, .42, (n, 1, 1))
    curves = np.where(rng.random((n, 1, 1)) > .45, np.tanh(r/span),
                      np.exp(-np.square(r/span)) * 2 - 1)
    hi = .5 + curves * sharp
    lo = hi.reshape(n, 4, 2, 4, 2).mean(axis=(2, 4))
    lo += rng.normal(size=lo.shape) * rng.uniform(0, .012, (n, 1, 1))
    # Bilinear tap at (1.75,1.75) and eight neighbours.
    a = (lo[:, :-1] + 3 * lo[:, 1:]) / 4
    b = (a[:, :, :-1] + 3 * a[:, :, 1:]) / 4
    center = b[:, 1, 1, None]
    x = 2*center - b.reshape(n, 9)[:, :4] - b.reshape(n, 9)[:, :4:-1]
    return x, hi[:, 4, 4, None] - center


if __name__ == "__main__":
    x, y = samples(60000)
    # Shared, odd-symmetric ReLU units. Linear ramps remain unchanged.
    weights = [rng.normal(0, .4, (4, 8)), np.full((1, 8), -.06),
               rng.normal(0, .1, (8, 1))]
    moments = [np.zeros_like(w) for w in weights]
    variances = [np.zeros_like(w) for w in weights]
    for step in range(4500):
        i = rng.integers(len(x), size=384)
        w, bias, v = weights
        a = x[i] @ w
        pos, neg = a + bias, -a + bias
        z = np.maximum(pos, 0) - np.maximum(neg, 0)
        err = z @ v - y[i]
        g = err @ v.T
        gp, gn = g * (pos > 0), g * (neg > 0)
        grads = (x[i].T @ (gp+gn), (gp-gn).sum(0), z.T @ err)
        for param, m, var, grad in zip(weights, moments, variances, grads):
            m[:] = .9*m + .1*grad
            var[:] = .999*var + .001*grad**2
            param -= (.001 if step < 3500 else .0002)*m/(np.sqrt(var)+1e-7)
    x, y = samples(12000)
    result = (np.maximum(x@w+bias, 0)-np.maximum(-x@w+bias, 0)) @ v
    print("Synthetic validation MSE (bilinear / learned)",
          np.mean(y**2), np.mean((y-result.clip(-.05, .05))**2))
    for k in range(8):
        print("    value+=%.7f*unit(dot(d,vec4(%s)),%.7f);" %
              (v[k, 0], ",".join("%.7f" % a for a in w[:, k]), bias[0, k]))
