#!/usr/bin/env python3
"""
clean_scan.py - repair the initial point cloud of a SasyaMetric scan in place.

Removes ARCore feature points that
  * have non-finite (NaN/Inf) coordinates (app versions <= 0.1.0 could export these), or
  * reproject badly: mean error > --max-error px over their observations (ARCore moved them after observing them).
Their 2D observations are removed from the images, tracks are rebuilt, and sparse/0/*.txt, sparse/0/*.bin and
points3D.ply are rewritten. Camera poses and images are never modified. Originals are kept in sparse/0_orig/.

Usage:
  python tools/clean_scan.py data/scans/scan_20261123_222437 [--max-error 10]
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import shutil
import struct
from pathlib import Path

import numpy as np

_spec = importlib.util.spec_from_file_location("verify_scan", Path(__file__).with_name("verify_scan.py"))
vs = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(vs)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("scan", type=Path)
    ap.add_argument("--max-error", type=float, default=10.0, help="max mean reprojection error per point (px)")
    args = ap.parse_args()
    sp = args.scan / "sparse" / "0"
    cams = vs.read_cameras_txt(sp / "cameras.txt")
    imgs = vs.read_images_txt(sp / "images.txt")
    pts = vs.read_points_txt(sp / "points3D.txt")

    finite = {k for k, p in pts.items() if np.all(np.isfinite(p["xyz"]))}
    err_sum = {k: 0.0 for k in finite}
    err_n = {k: 0 for k in finite}
    for img in imgs.values():
        sel = [i for i, p in enumerate(img["pid"]) if p in finite]
        if not sel:
            continue
        X = np.array([pts[img["pid"][i]]["xyz"] for i in sel])
        uv, z = vs.project(cams[img["cam"]]["params"], vs.w2c_matrix(img), X)
        e = np.where(z > 0, np.linalg.norm(uv - img["xy"][sel], axis=1), 1e6)
        for i, ei in zip(sel, e):
            err_sum[img["pid"][i]] += float(ei)
            err_n[img["pid"][i]] += 1
    mean_err = {k: err_sum[k] / err_n[k] for k in finite if err_n[k] > 0}
    keep = {k for k, e in mean_err.items() if e <= args.max_error}
    if len(keep) < 50:
        keep = set(mean_err)
    print(f"points: {len(pts)} total, {len(pts) - len(finite)} non-finite, "
          f"{len(mean_err) - len(keep)} reprojection outliers (> {args.max_error}px) -> keeping {len(keep)}")

    # back up the original model once
    backup = args.scan / "sparse" / "0_orig"
    if not backup.exists():
        shutil.copytree(sp, backup)
        if (args.scan / "points3D.ply").exists():
            shutil.copy2(args.scan / "points3D.ply", backup / "points3D.ply")
        print(f"original model backed up to {backup}")

    # rebuild per-image observations and tracks
    tracks = {k: [] for k in keep}
    new_obs = {}
    for iid in sorted(imgs):
        img = imgs[iid]
        obs = [(x, y, int(p)) for (x, y), p in zip(img["xy"], img["pid"]) if p in keep]
        for idx, (_, _, p) in enumerate(obs):
            tracks[p].append((iid, idx))
        new_obs[iid] = obs
    pids = sorted(keep)

    with open(sp / "images.txt", "w") as f:
        f.write("# Image list with two lines of data per image:\n#   IMAGE_ID, QW, QX, QY, QZ, TX, TY, TZ, CAMERA_ID, NAME\n"
                f"#   POINTS2D[] as (X, Y, POINT3D_ID)\n# Number of images: {len(imgs)}\n")
        for iid in sorted(imgs):
            im = imgs[iid]
            f.write(f"{iid} {' '.join(repr(float(v)) for v in im['q'])} {' '.join(repr(float(v)) for v in im['t'])} "
                    f"{im['cam']} {im['name']}\n")
            f.write(" ".join(f"{x!r} {y!r} {p}" for x, y, p in ((float(a), float(b), c) for a, b, c in new_obs[iid])) + "\n")
    with open(sp / "images.bin", "wb") as f:
        f.write(struct.pack("<Q", len(imgs)))
        for iid in sorted(imgs):
            im = imgs[iid]
            f.write(struct.pack("<idddddddi", iid, *im["q"], *im["t"], im["cam"]))
            f.write(im["name"].encode() + b"\x00")
            f.write(struct.pack("<Q", len(new_obs[iid])))
            for x, y, p in new_obs[iid]:
                f.write(struct.pack("<ddq", x, y, p))
    with open(sp / "points3D.txt", "w") as f:
        f.write("# 3D point list with one line of data per point:\n"
                "#   POINT3D_ID, X, Y, Z, R, G, B, ERROR, TRACK[] as (IMAGE_ID, POINT2D_IDX)\n"
                f"# Number of points: {len(pids)}\n")
        for k in pids:
            p = pts[k]
            tr = " ".join(f"{a} {b}" for a, b in tracks[k])
            f.write(f"{k} {' '.join(repr(float(v)) for v in p['xyz'])} {' '.join(str(int(c)) for c in p['rgb'])} "
                    f"{mean_err[k]!r} {tr}\n")
    with open(sp / "points3D.bin", "wb") as f:
        f.write(struct.pack("<Q", len(pids)))
        for k in pids:
            p = pts[k]
            f.write(struct.pack("<QdddBBBd", k, *p["xyz"], *[int(c) for c in p["rgb"]], mean_err[k]))
            f.write(struct.pack("<Q", len(tracks[k])))
            for a, b in tracks[k]:
                f.write(struct.pack("<ii", a, b))
    with open(args.scan / "points3D.ply", "w") as f:
        f.write("ply\nformat ascii 1.0\ncomment SasyaMetric ARCore feature points (metres, +Y up), cleaned\n"
                f"element vertex {len(pids)}\nproperty float x\nproperty float y\nproperty float z\n"
                "property uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n")
        for k in pids:
            x, y, z = pts[k]["xyz"]
            r, g, b = (int(c) for c in pts[k]["rgb"])
            f.write(f"{x:.6f} {y:.6f} {z:.6f} {r} {g} {b}\n")

    meta_path = args.scan / "scan.json"
    if meta_path.exists():
        meta = json.loads(meta_path.read_text())
        errs = sorted(mean_err[k] for k in pids)
        meta["num_points"] = len(pids)
        q = meta.setdefault("quality", {})
        q["median_reprojection_error_px"] = errs[len(errs) // 2] if errs else None
        q["p90_reprojection_error_px"] = errs[int((len(errs) - 1) * 0.9)] if errs else None
        q["points_dropped_nonfinite"] = len(pts) - len(finite)
        q["points_dropped_reprojection_outliers"] = len(mean_err) - len(keep)
        q["max_point_reprojection_error_px"] = args.max_error
        meta["cleaned_by"] = "tools/clean_scan.py"
        meta_path.write_text(json.dumps(meta, indent=2))
    print("done - now run: python tools/verify_scan.py", args.scan, "--overlay 6")


if __name__ == "__main__":
    main()
