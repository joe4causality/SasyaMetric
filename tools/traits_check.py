#!/usr/bin/env python3
"""Independent PC check of the app's Phase 5 traits (height, volume, surface area, convex hull).

Rebuilds the same opacity field from a segment PLY with numpy, then uses scikit-image marching cubes for the
surface and scipy for the convex hull - different code from the app's surface nets and quickhull - and prints the
traits in cm, cm^2 and cm^3. With --traits it also compares against the phone's traits.json.

Needs: pip install numpy scipy scikit-image

  python3 tools/traits_check.py data/results/<scan>/app_<run>/seg_01_Plant_1.ply
  python3 tools/traits_check.py data/results/<scan>/app_<run>/ --traits      # every segment in traits.json
"""
import argparse
import json
import math
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ply_info import read_ply, sigmoid  # noqa: E402

ISO_OPACITY = 0.5
MIN_ALPHA = 0.01
MAX_VOXELS = 4_000_000
FRAGMENT_FRACTION = 0.005
GROUND_SEAL_M = 0.003
MAX_REACH_M = 0.05
THIN_RATIO = 1.5


def flat_covariances(d):
    """Covariances with the smallest axis of every splat set to 0 (as SplatModel.flatCovariances)."""
    q = np.stack([d["rot_0"], d["rot_1"], d["rot_2"], d["rot_3"]], 1).astype(float)
    q /= np.maximum(np.linalg.norm(q, axis=1, keepdims=True), 1e-12)
    w, x, y, z = q.T
    r = np.stack([
        1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
        2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
        2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)], 1).reshape(-1, 3, 3)
    v = np.exp(2 * np.stack([d["scale_0"], d["scale_1"], d["scale_2"]], 1).astype(float))
    v[np.arange(len(v)), np.argmin(v, 1)] = 0.0
    return np.einsum("nij,nj,nkj->nik", r, v, r)


def measure(path, voxel_m):
    from scipy import ndimage
    from scipy.spatial import ConvexHull
    from skimage import measure as skm

    d, _ = read_ply(path)
    pos = np.stack([d["x"], d["y"], d["z"]], 1).astype(np.float32).astype(float)
    alpha = sigmoid(d["opacity"].astype(np.float32).astype(float))
    cov = flat_covariances(d)
    used = np.nonzero(alpha >= MIN_ALPHA)[0]

    h = voxel_m
    while True:
        s2 = h * h / 4
        sd = np.sqrt(cov[used][:, [0, 1, 2], [0, 1, 2]] + s2)
        reach = np.where((alpha[used] >= 0.5)[:, None], np.minimum(1.2 * sd, MAX_REACH_M), 0.0)
        lo = (pos[used] - reach).min(0) - 3 * h
        hi = (pos[used] + reach).max(0) + 3 * h
        dims = np.ceil((hi - lo) / h).astype(int) + 1
        if dims.prod() <= MAX_VOXELS:
            break
        h *= (dims.prod() / MAX_VOXELS) ** (1 / 3) * 1.02
    nx, ny, nz = dims
    f = np.zeros((nx, ny, nz), np.float64)
    for i in used:
        c = cov[i] + np.eye(3) * s2
        try:
            inv = np.linalg.inv(c)
        except np.linalg.LinAlgError:
            continue
        if np.linalg.det(c) <= 0:
            continue
        e = np.minimum(3 * np.sqrt(np.diag(c)), MAX_REACH_M)
        i0 = np.maximum(0, np.ceil((pos[i] - e - lo) / h).astype(int))
        i1 = np.minimum(dims - 1, np.floor((pos[i] + e - lo) / h).astype(int))
        if np.any(i1 < i0):
            continue
        ax = [lo[k] + np.arange(i0[k], i1[k] + 1) * h - pos[i][k] for k in range(3)]
        dx, dy, dz = np.meshgrid(*ax, indexing="ij")
        dd = np.stack([dx, dy, dz], -1)
        qf = np.einsum("...i,ij,...j->...", dd, inv, dd)
        o = np.where(qf < 9.0, np.minimum(0.99, alpha[i] * np.exp(-0.5 * qf)), 0.0)
        f[i0[0]:i1[0] + 1, i0[1]:i1[1] + 1, i0[2]:i1[2] + 1] += -np.log1p(-o)
    f = f.astype(np.float32)
    iso = np.float32(-math.log(1 - ISO_OPACITY))
    f[:2, :, :] = 0; f[-2:, :, :] = 0; f[:, :2, :] = 0; f[:, -2:, :] = 0; f[:, :, :2] = 0; f[:, :, -2:] = 0

    solid = f >= iso
    n_solid = int(solid.sum())
    lab, n = ndimage.label(solid, structure=np.ones((3, 3, 3)))
    sizes = np.bincount(lab.ravel())[1:]
    min_keep = min(sizes.max(), max(8, round(FRAGMENT_FRACTION * n_solid)))
    drop = np.isin(lab, np.nonzero(sizes < min_keep)[0] + 1)
    removed = int(drop.sum())
    f[drop] = 0
    solid &= ~drop

    # hollows: empty space above the ground seal not connected to the sides or the top
    y_low = int(np.nonzero(solid.any(axis=(0, 2)))[0].min())
    y_seal = min(ny - 1, y_low + round(GROUND_SEAL_M / h))
    empty = ~solid
    empty[:, :y_seal, :] = False
    elab, _ = ndimage.label(empty)  # 6-connected
    seeds = np.zeros_like(empty)
    seeds[0, y_seal:, :] = True; seeds[-1, y_seal:, :] = True; seeds[:, y_seal:, 0] = True; seeds[:, y_seal:, -1] = True
    seeds[:, -1, :] = True
    outside_ids = np.unique(elab[seeds & empty])
    hollow = empty & ~np.isin(elab, outside_ids)
    for y in range(y_seal - 1, max(y_low, 1) - 1, -1):
        hollow[:, y, :] |= hollow[:, y + 1, :] & ~solid[:, y, :]
    hollow[[0, -1], :, :] = False; hollow[:, [0, -1], :] = False; hollow[:, :, [0, -1]] = False
    f[hollow] = np.maximum(f[hollow], 2 * iso)
    filled = int(hollow.sum())

    verts, faces, _, _ = skm.marching_cubes(f, level=float(iso), spacing=(h, h, h))
    verts = verts + lo
    area = skm.mesh_surface_area(verts, faces)
    tri = verts[faces] - verts.mean(0)
    volume = abs(np.einsum("ij,ij->i", tri[:, 0], np.cross(tri[:, 1], tri[:, 2])).sum() / 6)
    hull = ConvexHull(verts)

    # height from the centres of the splats that form the shape
    g = np.rint((pos[used] - lo) / h).astype(int)
    ok = np.all((g >= 0) & (g < dims), 1)
    g = g[ok]
    in_shape = solid[g[:, 0], g[:, 1], g[:, 2]]
    ys = pos[used][ok][in_shape, 1]
    return dict(
        voxel_mm=h * 1e3, splats=len(pos), height_cm=(ys.max() - ys.min()) * 100,
        surface_height_cm=(verts[:, 1].max() - verts[:, 1].min()) * 100,
        volume_cm3=volume * 1e6, surface_area_cm2=area * 1e4,
        hull_volume_cm3=hull.volume * 1e6, hull_area_cm2=hull.area * 1e4,
        thin=bool(volume / (area * h) < THIN_RATIO), leaf_area_one_side_cm2=area / 2 * 1e4,
        removed_percent=100 * removed / max(1, n_solid), filled_voxels=filled, triangles=len(faces),
    )


KEYS = ["height_cm", "volume_cm3", "surface_area_cm2", "hull_volume_cm3", "hull_area_cm2"]


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("paths", nargs="+", help="segment PLY files, or a run folder with --traits")
    ap.add_argument("--voxel-mm", type=float, default=1.5)
    ap.add_argument("--traits", action="store_true", help="check every segment listed in <run folder>/traits.json")
    a = ap.parse_args()
    jobs = []
    if a.traits:
        for run in a.paths:
            t = json.load(open(os.path.join(run, "traits.json")))
            for s in t["segments"]:
                jobs.append((os.path.join(run, s["file"]), s, t.get("voxel_mm", a.voxel_mm)))
    else:
        jobs = [(p, None, a.voxel_mm) for p in a.paths]
    for path, phone, vox in jobs:
        r = measure(path, vox / 1000)
        print(f"{os.path.basename(path)}  (voxel {r['voxel_mm']:.2f} mm, {r['triangles']:,} triangles, "
              f"fragments removed {r['removed_percent']:.1f} %, hollow voxels filled {r['filled_voxels']:,})")
        for k in KEYS + ["leaf_area_one_side_cm2", "surface_height_cm"]:
            line = f"  {k:24s} {r[k]:10.2f}"
            if phone is not None and k in phone and phone[k] is not None:
                diff = 100 * (r[k] - phone[k]) / phone[k] if phone[k] else 0.0
                line += f"   phone {phone[k]:10.2f}   {diff:+5.1f} %"
            print(line)
        print(f"  thin (leaves)            {r['thin']}")


if __name__ == "__main__":
    main()
