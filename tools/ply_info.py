#!/usr/bin/env python3
"""Summarise a 3D Gaussian splat PLY (Brush / INRIA layout) and optionally compare it with a reference model.

    python tools/ply_info.py data/results/<scan>/app_<run>/splat_6000.ply
    python tools/ply_info.py MODEL.ply --scan data/scans/<scan_id>            # + splats near the scan centre
    python tools/ply_info.py MODEL.ply --ref OTHER.ply --scan data/scans/<id>  # side-by-side comparison

Positions are in the ARCore world frame (metres, +Y up = gravity), so "near the scan centre" uses a vertical
cylinder around scan.json's scan_center. The extents printed for that region are a rough preview only, not trait
measurements (those come in Phase 5, after rescaling and segmentation).
"""
import argparse
import json
import os
import sys

import numpy as np

PLY_TYPES = {"float": "<f4", "float32": "<f4", "double": "<f8", "uchar": "u1", "uint8": "u1",
             "int": "<i4", "int32": "<i4", "uint": "<u4", "uint32": "<u4", "short": "<i2", "ushort": "<u2"}


def read_ply(path):
    with open(path, "rb") as f:
        if f.readline().strip() != b"ply":
            raise ValueError(f"{path}: not a PLY file")
        props, comments, count, fmt = [], [], None, None
        while True:
            line = f.readline()
            if not line:
                raise ValueError(f"{path}: header has no end_header")
            t = line.decode("ascii", "replace").strip()
            if t == "end_header":
                break
            parts = t.split()
            if parts[0] == "format":
                fmt = parts[1]
            elif parts[0] == "comment":
                comments.append(t[len("comment "):])
            elif parts[0] == "element":
                if parts[1] != "vertex" and count is None:
                    raise ValueError(f"{path}: first element is {parts[1]}, expected vertex")
                if parts[1] == "vertex":
                    count = int(parts[2])
            elif parts[0] == "property" and count is not None:
                if parts[1] == "list":
                    raise ValueError(f"{path}: list properties are not supported")
                props.append((parts[2], PLY_TYPES[parts[1]]))
        if fmt != "binary_little_endian":
            raise ValueError(f"{path}: format {fmt} not supported (expected binary_little_endian)")
        data = np.fromfile(f, dtype=np.dtype(props), count=count)
    if len(data) != count:
        raise ValueError(f"{path}: file truncated ({len(data)} of {count} splats)")
    return data, comments


def sigmoid(x):
    return 1.0 / (1.0 + np.exp(-x))


def summarise(path, scan=None, radius=0.25):
    d, comments = read_ply(path)
    names = d.dtype.names
    xyz = np.stack([d["x"], d["y"], d["z"]], axis=1).astype(np.float64)
    finite = np.isfinite(xyz).all(axis=1)
    rest = [n for n in names if n.startswith("f_rest_")]
    sh_degree = {0: 0, 9: 1, 24: 2, 45: 3}.get(len(rest), None)
    s = {
        "file": path,
        "bytes": os.path.getsize(path),
        "splats": int(len(d)),
        "sh_degree": sh_degree,
        "non_finite_positions": int((~finite).sum()),
        "comments": comments,
    }
    xyz = xyz[finite]
    lo, hi = np.percentile(xyz, 1, axis=0), np.percentile(xyz, 99, axis=0)
    s["extent_p1_p99_m"] = (hi - lo).round(3).tolist()
    s["bbox_p1_m"], s["bbox_p99_m"] = lo.round(3).tolist(), hi.round(3).tolist()
    if "opacity" in names:
        op = sigmoid(d["opacity"].astype(np.float64))[finite]
        s["opacity_median"] = round(float(np.median(op)), 3)
        s["opacity_gt_0.5_frac"] = round(float((op > 0.5).mean()), 3)
    if all(f"scale_{i}" in names for i in range(3)):
        sc = np.exp(np.stack([d[f"scale_{i}"] for i in range(3)], axis=1).astype(np.float64))[finite]
        s["scale_max_axis_median_mm"] = round(float(np.median(sc.max(axis=1))) * 1000, 2)
        s["scale_max_axis_p99_mm"] = round(float(np.percentile(sc.max(axis=1), 99)) * 1000, 1)

    if scan:
        meta = json.load(open(os.path.join(scan, "scan.json")))
        c = np.array(meta["scan_center"], dtype=np.float64)
        horiz = np.hypot(xyz[:, 0] - c[0], xyz[:, 2] - c[2])
        near = horiz < radius
        s["region"] = f"vertical cylinder r={radius:.2f} m around scan_center {np.round(c, 3).tolist()}"
        s["splats_in_region"] = int(near.sum())
        s["splats_in_region_frac"] = round(float(near.mean()), 3)
        if near.sum() > 100:
            r = xyz[near]
            if "opacity" in names:
                r = r[op[near] > 0.5]  # ignore faint floaters for the extent preview
            if len(r) > 100:
                y_lo, y_hi = np.percentile(r[:, 1], [1, 99.5])
                s["region_vertical_extent_m"] = round(float(y_hi - y_lo), 3)
                s["region_y_range_m"] = [round(float(y_lo), 3), round(float(y_hi), 3)]
    return s


def show(s):
    print(f"\n== {s['file']}")
    print(f"   {s['splats']:,} splats, SH degree {s['sh_degree']}, {s['bytes'] / 1e6:.1f} MB"
          + (f", {s['non_finite_positions']} NON-FINITE positions" if s["non_finite_positions"] else ""))
    for c in s["comments"]:
        print(f"   comment: {c}")
    print(f"   extent (1-99 %): {s['extent_p1_p99_m']} m   from {s['bbox_p1_m']} to {s['bbox_p99_m']}")
    if "opacity_median" in s:
        print(f"   opacity: median {s['opacity_median']}, {s['opacity_gt_0.5_frac'] * 100:.0f} % above 0.5")
    if "scale_max_axis_median_mm" in s:
        print(f"   splat size (largest axis): median {s['scale_max_axis_median_mm']} mm, 99th pct {s['scale_max_axis_p99_mm']} mm")
    if "region" in s:
        print(f"   {s['region']}: {s['splats_in_region']:,} splats ({s['splats_in_region_frac'] * 100:.0f} %)")
        if "region_vertical_extent_m" in s:
            print(f"   vertical extent there (opaque splats, 1-99.5 %): {s['region_vertical_extent_m'] * 1000:.0f} mm "
                  f"(y {s['region_y_range_m'][0]} .. {s['region_y_range_m'][1]} m; ARCore metres, before rescaling)")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("ply")
    ap.add_argument("--ref", help="reference PLY to compare with (e.g. the CLI run with the same profile)")
    ap.add_argument("--scan", help="scan folder (for scan_center) to count splats on the plant")
    ap.add_argument("--radius", type=float, default=0.25, help="cylinder radius around scan_center in metres (0.25)")
    ap.add_argument("--json", help="also write the summary(ies) to this JSON file")
    a = ap.parse_args()

    try:
        out = [summarise(a.ply, a.scan, a.radius)]
        if a.ref:
            out.append(summarise(a.ref, a.scan, a.radius))
    except (OSError, ValueError, KeyError) as e:
        sys.exit(f"error: {e}")
    for s in out:
        show(s)
    if a.ref:
        m, r = out
        print("\n== comparison (model / reference)")
        print(f"   splats: {m['splats']:,} / {r['splats']:,}  ({m['splats'] / max(r['splats'], 1) * 100:.0f} %)")
        if "splats_in_region" in m:
            print(f"   splats on the plant region: {m['splats_in_region']:,} / {r['splats_in_region']:,}")
        if "region_vertical_extent_m" in m and "region_vertical_extent_m" in r:
            print(f"   vertical extent: {m['region_vertical_extent_m'] * 1000:.0f} / {r['region_vertical_extent_m'] * 1000:.0f} mm")
    if a.json:
        with open(a.json, "w") as f:
            json.dump(out if a.ref else out[0], f, indent=2)
        print(f"\nsummary written to {a.json}")


if __name__ == "__main__":
    main()
