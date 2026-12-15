"""Python port of app/.../measure/BoxFitter.kt — keep the two in sync.

World frame: metres, +Y up (ARKit and ARCore agree on this).
"""
from __future__ import annotations

import math
from dataclasses import dataclass

import numpy as np


@dataclass
class UprightBox:
    length: float
    width: float
    height: float
    center: np.ndarray  # (3,)
    yaw_rad: float


def quantile(sorted_vals: np.ndarray, q: float) -> float:
    """Nearest-rank quantile; rounds half up like Kotlin's Math.round."""
    idx = int(math.floor(q * (len(sorted_vals) - 1) + 0.5))
    return float(sorted_vals[min(max(idx, 0), len(sorted_vals) - 1)])


def convex_hull(points: np.ndarray) -> np.ndarray:
    """Andrew's monotone chain on (N, 2); CCW, collinear points dropped."""
    pts = sorted(set(map(tuple, points.tolist())))
    if len(pts) < 3:
        return np.array(pts, dtype=float).reshape(-1, 2)

    def cross(o, a, b):
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    lower: list = []
    for p in pts:
        while len(lower) >= 2 and cross(lower[-2], lower[-1], p) <= 0.0:
            lower.pop()
        lower.append(p)
    upper: list = []
    for p in reversed(pts):
        while len(upper) >= 2 and cross(upper[-2], upper[-1], p) <= 0.0:
            upper.pop()
        upper.append(p)
    return np.array(lower[:-1] + upper[:-1], dtype=float)


def min_area_rect(hull: np.ndarray):
    """Returns (ca, cb, angle, along, across) of the min-area enclosing rectangle."""
    best = None
    best_area = math.inf
    n = len(hull)
    for i in range(n):
        p, q = hull[i], hull[(i + 1) % n]
        d = q - p
        length = math.hypot(d[0], d[1])
        if length < 1e-12:
            continue
        ua, ub = d / length
        u = hull[:, 0] * ua + hull[:, 1] * ub
        v = -hull[:, 0] * ub + hull[:, 1] * ua
        area = (u.max() - u.min()) * (v.max() - v.min())
        if area < best_area:
            best_area = area
            cu = (u.min() + u.max()) / 2.0
            cv = (v.min() + v.max()) / 2.0
            best = (cu * ua - cv * ub, cu * ub + cv * ua, math.atan2(ub, ua),
                    u.max() - u.min(), v.max() - v.min())
    if best is None:
        a, b = (hull[0] if len(hull) else (0.0, 0.0))
        return float(a), float(b), 0.0, 0.0, 0.0
    return best


def fit_upright(points: np.ndarray, ground_y: float | None = None, trim: float = 0.02) -> UprightBox | None:
    """Same algorithm as BoxFitter.fitUpright: trimmed-quantile inliers in a PCA frame,
    then the min-area rectangle of the footprint hull; height from Y quantiles / ground."""
    points = np.asarray(points, dtype=float)
    if len(points) < 10:
        return None
    if not 0.0 <= trim <= 0.2:
        raise ValueError("trim must be within 0.0..0.2")

    mx, mz = points[:, 0].mean(), points[:, 2].mean()
    dx, dz = points[:, 0] - mx, points[:, 2] - mz
    sxx, sxz, szz = (dx * dx).sum(), (dx * dz).sum(), (dz * dz).sum()
    yaw = 0.5 * math.atan2(2.0 * sxz, sxx - szz)
    c, s = math.cos(yaw), math.sin(yaw)
    us = dx * c + dz * s
    vs = -dx * s + dz * c
    ys = points[:, 1]

    u_s, v_s, y_s = np.sort(us), np.sort(vs), np.sort(ys)
    u_lo, u_hi = quantile(u_s, trim), quantile(u_s, 1.0 - trim)
    v_lo, v_hi = quantile(v_s, trim), quantile(v_s, 1.0 - trim)
    y_lo, y_hi = quantile(y_s, trim), quantile(y_s, 1.0 - trim)

    keep = (us >= u_lo) & (us <= u_hi) & (vs >= v_lo) & (vs <= v_hi) & (ys >= y_lo) & (ys <= y_hi)
    footprint = points[keep][:, [0, 2]]
    if len(footprint) < 3:
        return None

    ca, cb, angle, along, across = min_area_rect(convex_hull(footprint))
    bottom = y_lo if ground_y is None else ground_y
    top = y_hi
    long_first = along >= across
    return UprightBox(
        length=max(along, across),
        width=min(along, across),
        height=top - bottom,
        center=np.array([ca, (bottom + top) / 2.0, cb]),
        yaw_rad=angle if long_first else angle + math.pi / 2.0,
    )
