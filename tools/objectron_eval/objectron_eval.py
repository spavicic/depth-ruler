#!/usr/bin/env python3
"""Evaluate DepthRuler's box fitting (boxfit.py == BoxFitter.kt) on Google's Objectron dataset.

For every annotated object it:
  1. accumulates the AR session's sparse feature points (ARKit, world frame, +Y up),
  2. crops them with the ground-truth box enlarged by a margin ("ideal segmentation"),
  3. removes the support plane (horizontal AR plane anchor under the object),
  4. fits an upright box and compares L/W/H with the annotation.

Step 2 uses ground truth on purpose: it isolates the geometry (point quality + fitting) from
segmentation, so the numbers are an upper bound for what the app pipeline can reach.

Only the small metadata files are downloaded (no videos). Objectron data is licensed under
C-UDA-1.0; nothing from it is stored in this repository.

    pip install -r requirements.txt
    python objectron_eval.py --categories cereal_box book --count 10
"""
from __future__ import annotations

import argparse
import csv
import math
import struct
import sys
import urllib.request
from pathlib import Path

import numpy as np

from boxfit import fit_upright

DATA_URL = "https://storage.googleapis.com/objectron"
PROTO_URL = "https://raw.githubusercontent.com/google-research-datasets/Objectron/master/objectron/schema/"
PROTOS = ["a_r_capture_metadata.proto", "object.proto", "annotation_data.proto"]


# --------------------------------------------------------------------------- I/O

def fetch(url: str, dest: Path) -> Path:
    """Download once into the cache."""
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    with urllib.request.urlopen(url, timeout=60) as r, open(tmp, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    tmp.replace(dest)
    return dest


def load_protos(cache: Path):
    """Fetches Objectron's .proto files and compiles them with the installed protobuf version
    (the pb2 files checked into the Objectron repo are too old for protobuf >= 4)."""
    src, gen = cache / "proto", cache / "proto_gen"
    for name in PROTOS:
        fetch(PROTO_URL + name, src / name)
    if not (gen / "annotation_data_pb2.py").exists():
        import grpc_tools
        from grpc_tools import protoc

        gen.mkdir(parents=True, exist_ok=True)
        include = Path(grpc_tools.__file__).parent / "_proto"
        args = ["protoc", f"-I{src}", f"-I{include}", f"--python_out={gen}"] + [str(src / n) for n in PROTOS]
        if protoc.main(args) != 0:
            raise RuntimeError("protoc failed")
    sys.path.insert(0, str(gen))
    import a_r_capture_metadata_pb2 as ar  # noqa: E402
    import annotation_data_pb2 as ann  # noqa: E402
    return ar, ann


def as_row_major(m: np.ndarray) -> np.ndarray:
    """4x4 with translation in the last column (Objectron's camera.transform convention).
    Transposes if the translation sits in the last row instead."""
    if np.abs(m[3, :3]).sum() > 1e-6 and np.abs(m[:3, 3]).sum() < 1e-9:
        return m.T
    return m


def read_geometry(path: Path, ar):
    """Returns (points (N,3), horizontal planes [(y, cx, cz, ex, ez)]) for a geometry.pbdata.
    Feature points are de-duplicated by identifier (latest observation wins)."""
    buf = path.read_bytes()
    points: dict[int, tuple] = {}
    planes: dict[str, tuple] = {}
    anon = -1
    i = 0
    while i + 4 <= len(buf):
        (n,) = struct.unpack_from("<I", buf, i)
        i += 4
        frame = ar.ARFrame()
        frame.ParseFromString(buf[i:i + n])
        i += n

        pc = frame.raw_feature_points
        ids = list(pc.identifier)
        for k, p in enumerate(pc.point):
            if k < len(ids):
                key = ids[k]
            else:
                key, anon = anon, anon - 1
            points[key] = (p.x, p.y, p.z)

        for a in frame.plane_anchor:
            if a.alignment != ar.ARPlaneAnchor.HORIZONTAL or len(a.transform) != 16:
                continue
            t = as_row_major(np.array(a.transform, dtype=float).reshape(4, 4))
            c = t @ np.array([a.center.x, a.center.y, a.center.z, 1.0])
            planes[a.identifier] = (c[1], c[0], c[2], a.extent.x, a.extent.z)

    pts = np.array(list(points.values()), dtype=float).reshape(-1, 3)
    return pts, list(planes.values())


# --------------------------------------------------------------------------- evaluation

def ground_truth(obj):
    """(R, t, scale, length, width, height, tilt_deg) of an annotated box. Height is the extent
    along the local axis closest to world up."""
    r = np.array(obj.rotation, dtype=float).reshape(3, 3)
    t = np.array(obj.translation, dtype=float)
    s = np.array(obj.scale, dtype=float)
    align = np.abs(r[1, :])  # cos(angle) between each local axis and world +Y
    k = int(np.argmax(align))
    tilt = math.degrees(math.acos(min(1.0, align[k])))
    footprint = [s[j] for j in range(3) if j != k]
    return r, t, s, max(footprint), min(footprint), s[k], tilt


def support_plane(planes, center: np.ndarray):
    """Highest horizontal plane below the object centre whose extent (generously) covers it."""
    best = None
    for y, cx, cz, ex, ez in planes:
        if y >= center[1]:
            continue
        if math.hypot(center[0] - cx, center[2] - cz) > math.hypot(ex, ez) / 2 + 0.2:
            continue
        if best is None or y > best:
            best = y
    return best


def evaluate_sequence(geometry: Path, annotation: Path, ar, ann, *, margin=0.03, rel_margin=0.10,
                      trim=0.02, max_tilt=15.0, use_plane=True, plane_clearance=0.01):
    points, planes = read_geometry(geometry, ar)
    seq = ann.Sequence()
    seq.ParseFromString(annotation.read_bytes())

    rows = []
    for idx, obj in enumerate(seq.objects):
        r, t, s, gl, gw, gh, tilt = ground_truth(obj)
        row = dict(object=idx, category=obj.category, tilt_deg=round(tilt, 1),
                   gt_l=gl, gt_w=gw, gt_h=gh, n_points=0, status="ok")
        if tilt > max_tilt:
            row["status"] = "skipped: tilted"
            rows.append(row)
            continue

        # "Ideal segmentation": points inside the GT box grown by margin, in the box frame.
        local = (points - t) @ r
        half = s / 2.0 * (1.0 + rel_margin) + margin
        crop = points[np.all(np.abs(local) <= half, axis=1)]

        plane_y = support_plane(planes, t) if use_plane else None
        if plane_y is not None:
            crop = crop[crop[:, 1] > plane_y + plane_clearance]
        row.update(n_points=len(crop), plane_y=plane_y)

        box = fit_upright(crop, ground_y=plane_y, trim=trim)
        if box is None:
            row["status"] = "skipped: too few points"
            rows.append(row)
            continue
        row.update(est_l=box.length, est_w=box.width, est_h=box.height,
                   err_l=box.length - gl, err_w=box.width - gw, err_h=box.height - gh)
        rows.append(row)
    return rows


def summarize(rows):
    ok = [r for r in rows if r["status"] == "ok"]
    print(f"\n{len(ok)} objects evaluated, {len(rows) - len(ok)} skipped")
    if not ok:
        return
    by_cat: dict[str, list] = {}
    for r in ok:
        by_cat.setdefault(r["category"], []).append(r)
    print(f"{'category':<12}{'n':>4}  {'median |err| cm  L / W / H':>28}  {'median rel. err  L / W / H':>28}")
    for cat, rs in sorted(by_cat.items()):
        abs_cm = [np.median([abs(r[f"err_{d}"]) * 100 for r in rs]) for d in "lwh"]
        rel = [np.median([abs(r[f"err_{d}"]) / r[f"gt_{d}"] * 100 for r in rs]) for d in "lwh"]
        print(f"{cat:<12}{len(rs):>4}  {abs_cm[0]:>10.1f} /{abs_cm[1]:>5.1f} /{abs_cm[2]:>5.1f}"
              f"  {rel[0]:>12.0f}% /{rel[1]:>4.0f}% /{rel[2]:>4.0f}%")


# --------------------------------------------------------------------------- CLI

def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--categories", nargs="+", default=["cereal_box", "book"],
                    help="bike book bottle camera cereal_box chair cup laptop shoe")
    ap.add_argument("--split", default="test", choices=["train", "test"])
    ap.add_argument("--count", type=int, default=10, help="sequences per category")
    ap.add_argument("--cache", type=Path, default=Path(".objectron_cache"))
    ap.add_argument("--csv", type=Path, default=Path("objectron_results.csv"))
    ap.add_argument("--trim", type=float, default=0.02)
    ap.add_argument("--margin", type=float, default=0.03, help="absolute crop margin, m")
    ap.add_argument("--max-tilt", type=float, default=15.0, help="skip boxes tilted more than this, deg")
    ap.add_argument("--no-plane", action="store_true", help="ignore AR plane anchors")
    args = ap.parse_args(argv)

    ar, ann = load_protos(args.cache)
    rows = []
    for cat in args.categories:
        index = fetch(f"{DATA_URL}/v1/index/{cat}_annotations_{args.split}",
                      args.cache / "index" / f"{cat}_{args.split}")
        ids = [line.strip() for line in index.read_text().splitlines() if line.strip()][: args.count]
        for vid in ids:
            print(f"{vid} ...", end=" ", flush=True)
            try:
                geo = fetch(f"{DATA_URL}/videos/{vid}/geometry.pbdata", args.cache / "videos" / vid / "geometry.pbdata")
                annf = fetch(f"{DATA_URL}/annotations/{vid}.pbdata", args.cache / "annotations" / f"{vid}.pbdata")
                seq_rows = evaluate_sequence(geo, annf, ar, ann, margin=args.margin, trim=args.trim,
                                             max_tilt=args.max_tilt, use_plane=not args.no_plane)
            except Exception as e:  # keep going on a bad sequence
                print(f"error: {e}")
                continue
            for r in seq_rows:
                r["sequence"] = vid
                if r["status"] == "ok":
                    print(f"L {r['est_l']*100:5.1f}/{r['gt_l']*100:5.1f}  W {r['est_w']*100:5.1f}/{r['gt_w']*100:5.1f}"
                          f"  H {r['est_h']*100:5.1f}/{r['gt_h']*100:5.1f} cm  ({r['n_points']} pts)")
                else:
                    print(r["status"])
            rows += seq_rows

    if rows:
        keys = sorted({k for r in rows for k in r}, key=lambda k: (k != "sequence", k))
        with open(args.csv, "w", newline="") as f:
            w = csv.DictWriter(f, fieldnames=keys)
            w.writeheader()
            w.writerows(rows)
        print(f"\nPer-object results: {args.csv}")
    summarize(rows)


if __name__ == "__main__":
    main()
