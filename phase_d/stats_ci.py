"""
E6 — confidence intervals for the Phase D scorers (stdlib only, like the rest of phase_d/).

Two intervals, because they answer different questions and the difference matters here:

  wilson(k, n)            Wilson score interval for a proportion k/n. Treats every unit (e.g.
                          every ground-truth medication across all captures) as an independent
                          Bernoulli trial. With 3 captures of the same 15 documents that is false
                          — captures of one document share text, layout and failure mode — so this
                          interval is too narrow. Reported for comparability with the usual
                          convention, never as the headline.
  cluster_bootstrap(...)  Percentile bootstrap that resamples *documents* with replacement and
                          recomputes the ratio statistic from all of each drawn document's
                          captures. Respects the within-document correlation; this is the
                          headline interval.
"""
from __future__ import annotations

import math
import random

Z95 = 1.959963984540054


def wilson(k: int, n: int, z: float = Z95) -> tuple[float, float]:
    if n == 0:
        return (float("nan"), float("nan"))
    p = k / n
    denom = 1 + z * z / n
    centre = (p + z * z / (2 * n)) / denom
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / denom
    return (max(0.0, centre - half), min(1.0, centre + half))


def cluster_bootstrap(clusters: dict[str, tuple[float, ...]], stat, b: int = 10000, seed: int = 20261029):
    """clusters: cluster id -> tuple of summed counts for that cluster (e.g. (matched, gt, fab)).
    stat: function of the element-wise summed tuple -> float (nan allowed, e.g. 0/0 precision).
    Returns the 2.5/97.5 percentiles over resamples where stat is defined."""
    rng = random.Random(seed)
    keys = sorted(clusters)
    vals = []
    for _ in range(b):
        draw = [clusters[rng.choice(keys)] for _ in keys]
        total = tuple(sum(x) for x in zip(*draw))
        v = stat(total)
        if not math.isnan(v):
            vals.append(v)
    if not vals:
        return (float("nan"), float("nan"))
    vals.sort()
    return (vals[int(0.025 * (len(vals) - 1))], vals[int(0.975 * (len(vals) - 1))])


def ratio(num: float, den: float) -> float:
    return num / den if den else float("nan")


def f1(p: float, r: float) -> float:
    return 2 * p * r / (p + r) if (p + r) and not (math.isnan(p) or math.isnan(r)) else float("nan")


def fmt_ci(ci: tuple[float, float], pct: bool = True) -> str:
    lo, hi = ci
    if math.isnan(lo):
        return "n/a"
    return f"{lo:.0%}–{hi:.0%}" if pct else f"{lo:.2f}–{hi:.2f}"
