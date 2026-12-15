"""pytest tests: boxfit parity with the Kotlin tests + an end-to-end run on a synthetic Objectron
sequence written with the real protobuf schema (needs network once to fetch the .proto files)."""
import math
import struct
from pathlib import Path

import numpy as np
import pytest

from boxfit import convex_hull, fit_upright, min_area_rect
import objectron_eval as ev


def synthetic_box(l, w, h, yaw_deg, origin, n=11):
    yaw = math.radians(yaw_deg)
    c, s = math.cos(yaw), math.sin(yaw)
    g = np.linspace(0, 1, n)
    u, v, y = np.meshgrid(-l / 2 + l * g, -w / 2 + w * g, h * g, indexing="ij")
    u, v, y = u.ravel(), v.ravel(), y.ravel()
    return np.c_[origin[0] + u * c - v * s, origin[1] + y, origin[2] + u * s + v * c]


# --- parity with BoxFitterTest.kt -------------------------------------------------------------

def test_rotated_box():
    o = np.array([1.2, -0.8, -2.5])
    b = fit_upright(synthetic_box(0.40, 0.20, 0.30, 30.0, o), trim=0.0)
    assert b.length == pytest.approx(0.40, abs=1e-6)
    assert b.width == pytest.approx(0.20, abs=1e-6)
    assert b.height == pytest.approx(0.30, abs=1e-6)
    assert b.center == pytest.approx([o[0], o[1] + 0.15, o[2]], abs=1e-6)
    assert math.degrees(b.yaw_rad) % 180 == pytest.approx(30.0, abs=1e-4)


def test_ground_plane_overrides_bottom():
    b = fit_upright(synthetic_box(0.5, 0.3, 0.2, 0.0, [0, 0.05, 0]), ground_y=0.0, trim=0.0)
    assert b.height == pytest.approx(0.25, abs=1e-6)


def test_uneven_density():
    l, w, yaw = 0.40, 0.20, math.radians(25)
    c, s = math.cos(yaw), math.sin(yaw)
    world = lambda u, v, y: [u * c - v * s, y, u * s + v * c]  # noqa: E731
    pts = list(synthetic_box(l, w, 0.30, 25.0, [0, 0, 0], n=5))
    for t in np.linspace(0, 1, 400):
        pts += [world(t * l / 2, -w / 2, 0.15), world(l / 2, -w / 2 + t * w / 2, 0.15)]
    b = fit_upright(np.array(pts), trim=0.0)
    assert (b.length, b.width, b.height) == pytest.approx((l, w, 0.30), abs=1e-6)


def test_hull_and_rect_of_square():
    sq = np.array([[0, 0], [1, 0], [1, 1], [0, 1], [0.5, 0.5], [0.5, 0]], dtype=float)
    hull = convex_hull(sq)
    assert len(hull) == 4
    ca, cb, _, along, across = min_area_rect(hull)
    assert (along * across, ca, cb) == pytest.approx((1.0, 0.5, 0.5))


# --- end-to-end on a synthetic sequence --------------------------------------------------------

@pytest.fixture(scope="module")
def protos(tmp_path_factory):
    return ev.load_protos(tmp_path_factory.mktemp("cache"))


def write_sequence(tmp: Path, ar, ann, *, l, w, h, yaw_deg, table_y, noise, rng):
    """Box on a table, feature points on the top and two side faces + table + outliers."""
    yaw = math.radians(yaw_deg)
    # Local axes: x = length, y = up, z = width (Objectron's unit box, +y = top face).
    r = np.array([[math.cos(yaw), 0, -math.sin(yaw)], [0, 1, 0], [math.sin(yaw), 0, math.cos(yaw)]])
    t = np.array([0.4, table_y + h / 2, -0.9])

    def face(n, fixed_axis, value):
        p = rng.uniform(-0.5, 0.5, (n, 3)) * [l, h, w]
        p[:, fixed_axis] = value
        return p

    local = np.vstack([face(300, 1, h / 2), face(200, 0, l / 2), face(150, 2, -w / 2)])
    pts = local @ r.T + t + rng.normal(0, noise, (len(local), 3))
    table = np.c_[rng.uniform(-0.6, 1.4, 400), np.full(400, table_y), rng.uniform(-1.9, 0.1, 400)]
    table = table[np.any(np.abs((table - t) @ r) > [l / 2, 1, w / 2], axis=1)]  # not under the box
    outliers = t + rng.uniform(-0.3, 0.3, (5, 3))
    all_pts = np.vstack([pts, table + rng.normal(0, noise, table.shape), outliers])

    geo = tmp / "geometry.pbdata"
    with open(geo, "wb") as f:
        for k, chunk in enumerate(np.array_split(np.arange(len(all_pts)), 5)):
            frame = ar.ARFrame(timestamp=float(k))
            for i in chunk:
                x, y, z = all_pts[i]
                frame.raw_feature_points.point.add(x=x, y=y, z=z)
                frame.raw_feature_points.identifier.append(int(i))
            plane = frame.plane_anchor.add(identifier="table", alignment=ar.ARPlaneAnchor.HORIZONTAL)
            plane.transform.extend([1, 0, 0, 0.3, 0, 1, 0, table_y, 0, 0, 1, -0.8, 0, 0, 0, 1])
            plane.center.x, plane.center.y, plane.center.z = 0.0, 0.0, 0.0
            plane.extent.x, plane.extent.y, plane.extent.z = 1.5, 0.0, 1.5
            msg = frame.SerializeToString()
            f.write(struct.pack("<I", len(msg)) + msg)

    seq = ann.Sequence()
    obj = seq.objects.add(id=0, category="cereal_box")
    obj.rotation.extend(r.ravel().tolist())
    obj.translation.extend(t.tolist())
    obj.scale.extend([l, h, w])
    annf = tmp / "annotation.pbdata"
    annf.write_bytes(seq.SerializeToString())
    return geo, annf


def test_end_to_end_synthetic(protos, tmp_path):
    ar, ann = protos
    rng = np.random.default_rng(7)
    geo, annf = write_sequence(tmp_path, ar, ann, l=0.30, w=0.08, h=0.22, yaw_deg=35,
                               table_y=-0.75, noise=0.003, rng=rng)
    (row,) = ev.evaluate_sequence(geo, annf, ar, ann)
    assert row["status"] == "ok"
    assert row["plane_y"] == pytest.approx(-0.75)
    assert (row["gt_l"], row["gt_w"], row["gt_h"]) == pytest.approx((0.30, 0.08, 0.22))
    assert abs(row["err_l"]) < 0.015
    assert abs(row["err_w"]) < 0.015
    assert abs(row["err_h"]) < 0.015


def test_tilted_box_is_skipped(protos, tmp_path):
    ar, ann = protos
    seq = ann.Sequence()
    obj = seq.objects.add(id=0, category="book")
    a = math.radians(40)
    obj.rotation.extend([1, 0, 0, 0, math.cos(a), -math.sin(a), 0, math.sin(a), math.cos(a)])
    obj.translation.extend([0, 0, 0])
    obj.scale.extend([0.2, 0.03, 0.15])
    (tmp_path / "a.pbdata").write_bytes(seq.SerializeToString())
    (tmp_path / "g.pbdata").write_bytes(b"")
    (row,) = ev.evaluate_sequence(tmp_path / "g.pbdata", tmp_path / "a.pbdata", ar, ann)
    assert row["status"] == "skipped: tilted"
