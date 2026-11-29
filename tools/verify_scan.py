#!/usr/bin/env python3
"""
verify_scan.py - sanity-check a SasyaMetric capture before training 3DGS on it.

Checks (independently of the app code):
  1. COLMAP text model parses; binary model (if present) matches the text model.
  2. transforms.json (Nerfstudio, OpenGL c2w) agrees with COLMAP images (OpenCV w2c).
  3. Reprojection of points3D into every image vs. the stored 2D observations.
  4. Capture geometry: camera count, path length, distance to scan centre, viewing-angle coverage.
  5. Optional: draws projected points on a few images (--overlay N) so you can eyeball pose alignment.
     Coloured dots should sit on the textured features (leaf edges, pot rim, table pattern) they came from.

Usage:
  python tools/verify_scan.py data/scans/scan_20261123_101500 --overlay 6

Requires: numpy, Pillow  (pip install numpy pillow)
"""
from __future__ import annotations

import argparse
import json
import math
import struct
import sys
from pathlib import Path

import numpy as np

GL_TO_CV = np.diag([1.0, -1.0, -1.0, 1.0])


# ----------------------------------------------------------------------------- COLMAP readers
def qvec_to_rot(q):
    w, x, y, z = q
    return np.array([
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ])


def read_cameras_txt(p: Path):
    cams = {}
    for line in p.read_text().splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        e = line.split()
        cams[int(e[0])] = dict(model=e[1], w=int(e[2]), h=int(e[3]), params=np.array(list(map(float, e[4:]))))
    return cams


def read_images_txt(p: Path):
    imgs = {}
    lines = [l for l in p.read_text().splitlines() if not l.startswith("#")]
    for i in range(0, len(lines) - 1, 2):
        e = lines[i].split()
        if not e:
            continue
        pts = lines[i + 1].split()
        xy = np.array(pts, dtype=float).reshape(-1, 3) if pts else np.zeros((0, 3))
        imgs[int(e[0])] = dict(
            q=np.array(list(map(float, e[1:5]))), t=np.array(list(map(float, e[5:8]))),
            cam=int(e[8]), name=e[9], xy=xy[:, :2], pid=xy[:, 2].astype(np.int64),
        )
    return imgs


def read_points_txt(p: Path):
    pts = {}
    for line in p.read_text().splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        e = line.split()
        track = np.array(e[8:], dtype=np.int64).reshape(-1, 2)
        pts[int(e[0])] = dict(xyz=np.array(list(map(float, e[1:4]))), rgb=np.array(list(map(int, e[4:7]))),
                              err=float(e[7]), track=track)
    return pts


def read_cameras_bin(p: Path):
    cams = {}
    with open(p, "rb") as f:
        (n,) = struct.unpack("<Q", f.read(8))
        for _ in range(n):
            cid, model, w, h = struct.unpack("<iiQQ", f.read(24))
            assert model == 1, "expected PINHOLE (model id 1)"
            cams[cid] = dict(model="PINHOLE", w=w, h=h, params=np.array(struct.unpack("<4d", f.read(32))))
    return cams


def read_images_bin(p: Path):
    imgs = {}
    with open(p, "rb") as f:
        (n,) = struct.unpack("<Q", f.read(8))
        for _ in range(n):
            vals = struct.unpack("<idddddddi", f.read(64))
            name = b""
            while (c := f.read(1)) != b"\x00":
                name += c
            (np2,) = struct.unpack("<Q", f.read(8))
            arr = np.frombuffer(f.read(24 * np2), dtype=np.dtype([("x", "<f8"), ("y", "<f8"), ("id", "<i8")]))
            imgs[vals[0]] = dict(q=np.array(vals[1:5]), t=np.array(vals[5:8]), cam=vals[8], name=name.decode(),
                                 xy=np.stack([arr["x"], arr["y"]], 1) if np2 else np.zeros((0, 2)),
                                 pid=arr["id"].astype(np.int64))
    return imgs


def read_points_bin(p: Path):
    pts = {}
    with open(p, "rb") as f:
        (n,) = struct.unpack("<Q", f.read(8))
        for _ in range(n):
            pid, x, y, z, r, g, b, err = struct.unpack("<QdddBBBd", f.read(43))
            (tl,) = struct.unpack("<Q", f.read(8))
            track = np.frombuffer(f.read(8 * tl), dtype="<i4").reshape(-1, 2).astype(np.int64)
            pts[pid] = dict(xyz=np.array([x, y, z]), rgb=np.array([r, g, b]), err=err, track=track)
    return pts


# ----------------------------------------------------------------------------- helpers
def w2c_matrix(img):
    m = np.eye(4)
    m[:3, :3] = qvec_to_rot(img["q"])
    m[:3, 3] = img["t"]
    return m


def project(K, w2c, X):
    Xc = (w2c[:3, :3] @ X.T).T + w2c[:3, 3]
    z = Xc[:, 2]
    uv = np.stack([K[0] * Xc[:, 0] / z + K[2], K[1] * Xc[:, 1] / z + K[3]], 1)
    return uv, z


class Report:
    def __init__(self):
        self.fail = 0
        self.warn = 0

    def ok(self, cond, msg, warn_only=False):
        tag = "PASS" if cond else ("WARN" if warn_only else "FAIL")
        if not cond:
            if warn_only:
                self.warn += 1
            else:
                self.fail += 1
        print(f"[{tag}] {msg}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("scan", type=Path, help="scan directory (contains images/, sparse/0/, transforms.json)")
    ap.add_argument("--overlay", type=int, default=0, help="write N overlay images to <scan>/verify/")
    args = ap.parse_args()
    scan: Path = args.scan
    sp = scan / "sparse" / "0"
    rep = Report()

    cams = read_cameras_txt(sp / "cameras.txt")
    imgs = read_images_txt(sp / "images.txt")
    pts = read_points_txt(sp / "points3D.txt")
    print(f"Loaded {len(cams)} camera(s), {len(imgs)} images, {len(pts)} points from {sp}")
    rep.ok(len(imgs) >= 30, f"{len(imgs)} keyframes (>=30 recommended, 100-300 ideal)", warn_only=True)
    rep.ok(len(pts) >= 200, f"{len(pts)} initial points (>=200 recommended)", warn_only=True)
    nonfinite = [k for k, p in pts.items() if not np.all(np.isfinite(p["xyz"]))]
    rep.ok(not nonfinite, f"all points have finite coordinates ({len(nonfinite)} NaN/Inf found"
                          + (" - run: python tools/clean_scan.py <scan>" if nonfinite else "") + ")")

    # 1. binary == text
    if (sp / "images.bin").exists():
        cb, ib, pb = read_cameras_bin(sp / "cameras.bin"), read_images_bin(sp / "images.bin"), read_points_bin(sp / "points3D.bin")
        same = (cb.keys() == cams.keys() and all(np.allclose(cb[k]["params"], cams[k]["params"], equal_nan=True) for k in cams)
                and ib.keys() == imgs.keys()
                and all(np.allclose(ib[k]["q"], imgs[k]["q"]) and np.allclose(ib[k]["t"], imgs[k]["t"])
                        and ib[k]["name"] == imgs[k]["name"] and np.allclose(ib[k]["xy"], imgs[k]["xy"])
                        and np.array_equal(ib[k]["pid"], imgs[k]["pid"]) for k in imgs)
                and pb.keys() == pts.keys()
                and all(np.allclose(pb[k]["xyz"], pts[k]["xyz"], equal_nan=True) and np.array_equal(pb[k]["track"], pts[k]["track"]) for k in pts))
        rep.ok(same, "binary COLMAP model matches text model")

    # images exist
    missing = [i["name"] for i in imgs.values() if not (scan / "images" / i["name"]).exists()]
    rep.ok(not missing, f"all image files present ({len(missing)} missing)")

    # 2. transforms.json vs COLMAP
    tj = json.loads((scan / "transforms.json").read_text())
    by_id = {f["colmap_im_id"]: f for f in tj["frames"]}
    max_diff = 0.0
    for iid, img in imgs.items():
        c2w_gl_from_colmap = np.linalg.inv(w2c_matrix(img)) @ GL_TO_CV
        max_diff = max(max_diff, np.abs(c2w_gl_from_colmap - np.array(by_id[iid]["transform_matrix"])).max())
    rep.ok(max_diff < 1e-6, f"transforms.json c2w (OpenGL) == inverse(COLMAP w2c) * diag(1,-1,-1)  [max diff {max_diff:.2e}]")

    # rotation sanity: each R orthonormal with det +1
    dets = [np.linalg.det(qvec_to_rot(i["q"] / np.linalg.norm(i["q"]))) for i in imgs.values()]
    rep.ok(np.allclose(dets, 1.0, atol=1e-6), "all rotations are proper (det = +1)")

    # 3. reprojection
    errs, behind = [], 0
    for img in imgs.values():
        if len(img["pid"]) == 0:
            continue
        K = cams[img["cam"]]["params"]
        X = np.array([pts[p]["xyz"] for p in img["pid"]])
        ok = np.all(np.isfinite(X), axis=1)
        if not ok.any():
            continue
        uv, z = project(K, w2c_matrix(img), X[ok])
        behind += int((z <= 0).sum())
        errs.append(np.linalg.norm(uv - img["xy"][ok], axis=1))
    if errs:
        e = np.concatenate(errs)
        med, p90 = float(np.median(e)), float(np.percentile(e, 90))
        rep.ok(behind == 0, f"no observed point lies behind its camera ({behind} found)")
        rep.ok(med < 3.0, f"reprojection error median {med:.2f}px, p90 {p90:.2f}px "
                          f"(ARCore drift; <1.5px great, <3px OK, >5px re-capture)", warn_only=med < 5.0)
    else:
        rep.ok(False, "no 2D observations to check reprojection", warn_only=True)

    # 4. capture geometry
    centers = np.array([np.linalg.inv(w2c_matrix(i))[:3, 3] for i in imgs.values()])
    path = float(np.linalg.norm(np.diff(centers, axis=0), axis=1).sum()) if len(centers) > 1 else 0.0
    meta = json.loads((scan / "scan.json").read_text()) if (scan / "scan.json").exists() else {}
    finite_xyz = np.array([p["xyz"] for p in pts.values() if np.all(np.isfinite(p["xyz"]))])
    c = np.array(meta["scan_center"]) if meta.get("scan_center") else np.median(finite_xyz, 0)
    d = centers - c
    dist = np.linalg.norm(d, axis=1)
    elev = np.degrees(np.arctan2(d[:, 1], np.linalg.norm(d[:, [0, 2]], axis=1)))
    az = np.degrees(np.arctan2(d[:, 0], d[:, 2]))
    az_bins = len(np.unique(np.floor((az + 180) / 15)))
    print(f"      camera path length {path:.2f} m, distance to centre median {np.median(dist):.2f} m "
          f"(min {dist.min():.2f}, max {dist.max():.2f})")
    print(f"      elevation range {elev.min():.0f}..{elev.max():.0f} deg, azimuth sectors covered {az_bins}/24")
    rep.ok(az_bins >= 18, f"azimuth coverage {az_bins}/24 sectors (>=18 recommended for a full orbit)", warn_only=True)
    rep.ok(elev.max() - elev.min() >= 25, f"elevation spread {elev.max() - elev.min():.0f} deg (>=25 recommended)", warn_only=True)
    world_up_ok = abs(np.median(elev)) < 89
    rep.ok(world_up_ok, "world +Y is up (ARCore gravity alignment)")

    # 5. overlays
    if args.overlay > 0:
        from PIL import Image, ImageDraw
        out = scan / "verify"
        out.mkdir(exist_ok=True)
        good = [p for p in pts.values() if np.all(np.isfinite(p["xyz"]))]
        allX = np.array([p["xyz"] for p in good])
        allC = np.array([p["rgb"] for p in good])
        ids = sorted(imgs)
        for iid in [ids[int(i)] for i in np.linspace(0, len(ids) - 1, min(args.overlay, len(ids)))]:
            img = imgs[iid]
            K = cams[img["cam"]]["params"]
            im = Image.open(scan / "images" / img["name"]).convert("RGB")
            dr = ImageDraw.Draw(im)
            uv, z = project(K, w2c_matrix(img), allX)
            for (u, v), zz, col in zip(uv, z, allC):
                if zz > 0 and 0 <= u < im.width and 0 <= v < im.height:
                    dr.ellipse([u - 3, v - 3, u + 3, v + 3], outline=(255, 0, 0), width=2)
            for (u, v) in img["xy"]:
                dr.line([u - 6, v, u + 6, v], fill=(255, 255, 0), width=1)
                dr.line([u, v - 6, u, v + 6], fill=(255, 255, 0), width=1)
            im.save(out / f"overlay_{img['name']}", quality=88)
        print(f"      overlays written to {out} (red circles = projected 3D points, yellow + = stored observations)")

    print(f"\nResult: {rep.fail} failure(s), {rep.warn} warning(s)")
    sys.exit(1 if rep.fail else 0)


if __name__ == "__main__":
    main()
