#!/usr/bin/env python3
"""Crop a trained 3D Gaussian splat model with an upright (gravity-aligned) box. Works for any object.

    python tools/crop_model.py data/results/<scan>/app_<run>/splat_6000.ply --scan data/scans/<scan_id>
        default: 500 mm cube centred on the focus point (scan.json "scan_center"), like the app
    python tools/crop_model.py MODEL.ply --scan ... --size-mm 400      # a different cube
    python tools/crop_model.py MODEL.ply --scan ... --box crop_box.json  # a saved / edited box (e.g. from the app)
    python tools/crop_model.py MODEL.ply --scan ... --fit              # tight box around an object on a surface

Outputs next to the model (or in --out):
    <model>_crop.ply      splats whose centre lies inside the box (same PLY layout; the original is not changed)
    crop_box.json         the box (ARCore world: metres, +Y up), splat counts, table height, warnings
    crop_preview.jpg      box drawn on photos from several sides + top/side views before and after cropping

Tight fit (--fit, optional; for an object standing on a surface):
  1. Support surface: the densest 1 cm horizontal layer of opaque splats near the focus point, at or below it.
  2. Object: opaque splats above that surface, connected (1 cm voxels) to the focus point, so separate objects
     on the same table (ruler, bottles) are left out.
  3. Box: rotation about +Y that gives the smallest footprint; extents = full extent of that cluster + margin;
     bottom = support surface - 1 cm (keeps the base intact).
  With --fit, a face gets a warning if many opaque splats sit just outside it (possible cut leaf).

The box format (crop_box.json "box"): {"center": [x, y, z], "size": [sx, sy, sz], "yaw_deg": a}. Size is along the
box's own axes: x' and z' horizontal (x' = world X rotated by yaw about +Y), y vertical.
"""
import argparse
import json
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ply_info import read_ply, sigmoid  # noqa: E402

SH_C0 = 0.28209479177387814
FOCUS_OUTSIDE = "The focus point is outside the crop box: the scanned object is probably cut off"
OPAQUE = 0.5


# ---------------------------------------------------------------------------------------------- box geometry

def yaw_matrix(yaw_deg):
    a = math.radians(yaw_deg)
    c, s = math.cos(a), math.sin(a)
    # columns = box axes x', y, z' in world coordinates (rotation about +Y)
    return np.array([[c, 0.0, s], [0.0, 1.0, 0.0], [-s, 0.0, c]])


def to_box(p, box):
    return (p - np.asarray(box["center"])) @ yaw_matrix(box["yaw_deg"])


def inside(p, box, pad=0.0):
    q = np.abs(to_box(p, box))
    return np.all(q <= np.asarray(box["size"]) / 2 + pad, axis=1)


def corners(box):
    h = np.asarray(box["size"]) / 2
    local = np.array([[sx * h[0], sy * h[1], sz * h[2]] for sx in (-1, 1) for sy in (-1, 1) for sz in (-1, 1)])
    return local @ yaw_matrix(box["yaw_deg"]).T + np.asarray(box["center"])


EDGES = [(0, 1), (2, 3), (4, 5), (6, 7), (0, 2), (1, 3), (4, 6), (5, 7), (0, 4), (1, 5), (2, 6), (3, 7)]


# ---------------------------------------------------------------------------------------------- automatic box

def find_support_y(xyz, op, c):
    """Height of the surface the pot stands on: densest 1 cm layer of opaque splats within 0.30 m, at/below c."""
    r = np.hypot(xyz[:, 0] - c[0], xyz[:, 2] - c[2])
    sel = (r < 0.30) & (op > OPAQUE) & (xyz[:, 1] < c[1] + 0.02) & (xyz[:, 1] > c[1] - 0.60)
    y = xyz[sel, 1]
    if len(y) < 50:
        raise ValueError("too few opaque splats near the scan centre to find the support surface under the object")
    h, e = np.histogram(y, bins=np.arange(c[1] - 0.60, c[1] + 0.03, 0.01))
    k = int(np.argmax(h))
    layer = y[(y >= e[k] - 0.01) & (y < e[k + 1] + 0.01)]
    return float(np.median(layer))


def grow_cluster(pts, seed_xz, voxel=0.01, max_r=0.35):
    """Opaque points connected (26-neighbourhood, 1-voxel gap allowed) to the voxels nearest the seed column."""
    keys = np.floor(pts / voxel).astype(np.int64)
    occupied = {}
    for i, k in enumerate(map(tuple, keys)):
        occupied.setdefault(k, []).append(i)
    r = np.hypot(pts[:, 0] - seed_xz[0], pts[:, 2] - seed_xz[1])
    if r.min() > 0.08:
        raise ValueError("no opaque splats above the support surface within 8 cm of the scan centre")
    start = {tuple(k) for k in keys[r <= max(0.05, r.min() + 0.02)]}
    seen, stack = set(start), list(start)
    offs = [(dx, dy, dz) for dx in range(-2, 3) for dy in range(-2, 3) for dz in range(-2, 3) if (dx, dy, dz) != (0, 0, 0)]
    while stack:
        k = stack.pop()
        for dx, dy, dz in offs:
            n = (k[0] + dx, k[1] + dy, k[2] + dz)
            if n in occupied and n not in seen:
                ctr = (np.array(n) + 0.5) * voxel
                if math.hypot(ctr[0] - seed_xz[0], ctr[2] - seed_xz[1]) <= max_r:
                    seen.add(n)
                    stack.append(n)
    idx = [i for k in seen for i in occupied[k]]
    return np.array(sorted(idx))


def suggest_box(xyz, op, c, margin=0.02):
    support_y = find_support_y(xyz, op, c)
    above = (op > OPAQUE) & (xyz[:, 1] > support_y + 0.01) & (np.hypot(xyz[:, 0] - c[0], xyz[:, 2] - c[2]) < 0.40)
    pts = xyz[above]
    cl = pts[grow_cluster(pts, (c[0], c[2]))]
    if len(cl) < 30:
        raise ValueError(f"plant cluster too small ({len(cl)} opaque splats)")
    best = None
    for yaw in np.arange(0.0, 90.0, 1.0):
        q = cl @ yaw_matrix(yaw)
        lo, hi = q.min(axis=0), q.max(axis=0)
        area = (hi[0] - lo[0]) * (hi[2] - lo[2])
        if best is None or area < best[0]:
            best = (area, yaw, lo, hi)
    _, yaw, lo, hi = best
    lo = lo - margin
    hi = hi + margin
    bottom, top = support_y - 0.01, hi[1]
    center_local = np.array([(lo[0] + hi[0]) / 2, (bottom + top) / 2, (lo[2] + hi[2]) / 2])
    # centre is expressed in the rotated frame for x'/z' (y is world y): rotate back x', z'
    R = yaw_matrix(yaw)
    cx_w = R @ np.array([center_local[0], 0.0, center_local[2]])
    center = [float(cx_w[0]), float(center_local[1]), float(cx_w[2])]
    size = [float(hi[0] - lo[0]), float(top - bottom), float(hi[2] - lo[2])]
    return {"center": center, "size": size, "yaw_deg": float(yaw)}, support_y, len(cl)


def face_warnings(xyz, op, box, support_y, shell=0.03):
    """Opaque splats just outside each face (above the support surface): possible cut leaves."""
    q = to_box(xyz, box)
    h = np.asarray(box["size"]) / 2
    opaque = (op > OPAQUE) & (xyz[:, 1] > support_y + 0.01)
    inside_n = int((opaque & np.all(np.abs(q) <= h, axis=1)).sum())
    out = []
    names = {0: "x'", 1: "y (top)", 2: "z'"}
    for ax in (0, 1, 2):
        for sgn in (-1, 1):
            if ax == 1 and sgn < 0:
                continue  # bottom face sits in the table
            other = [a for a in (0, 1, 2) if a != ax]
            m = opaque & (sgn * q[:, ax] > h[ax]) & (sgn * q[:, ax] <= h[ax] + shell)
            for a in other:
                m &= np.abs(q[:, a]) <= h[a]
            n = int(m.sum())
            if n > max(15, 0.02 * inside_n):
                face = ("+" if sgn > 0 else "-") + names[ax] if ax != 1 else names[ax]
                out.append(f"{n} opaque splats within {shell * 100:.0f} cm outside face {face}: check for a cut leaf")
    return out


# ---------------------------------------------------------------------------------------------- previews

def dc_rgb(d):
    rgb = 0.5 + SH_C0 * np.stack([d["f_dc_0"], d["f_dc_1"], d["f_dc_2"]], axis=1).astype(np.float64)
    return (np.clip(rgb, 0, 1) * 255).astype(np.uint8)


def ortho(xyz, rgb, op, box, view, extent, px=420, title=""):
    """Point render looking down (-Y, view='top') or along the box z' axis (view='side'); painter's order."""
    q = to_box(xyz, box)
    if view == "top":
        u, v, depth = q[:, 0], -q[:, 2], q[:, 1]          # look down: larger y is nearer
    else:
        u, v, depth = q[:, 0], q[:, 1], q[:, 2]           # look along -z': larger z' is nearer
    s = px / extent
    iu = np.round(u * s + px / 2).astype(int)
    iv = np.round(px / 2 - v * s).astype(int)
    keep = (op > 0.15) & (iu >= 1) & (iu < px - 1) & (iv >= 1) & (iv < px - 1)
    order = np.argsort(depth[keep])
    iu, iv, col = iu[keep][order], iv[keep][order], rgb[keep][order]
    img = np.full((px, px, 3), 40, np.uint8)  # dark: the cream pot and pale leaves stay visible
    for du in (0, 1):
        for dv in (0, 1):
            img[iv + dv, iu + du] = col
    im = Image.fromarray(img)
    dr = ImageDraw.Draw(im)
    h = np.asarray(box["size"]) / 2
    if view == "top":
        rect = [(-h[0], -h[2]), (h[0], -h[2]), (h[0], h[2]), (-h[0], h[2])]
        pts = [(x * s + px / 2, px / 2 + z * s) for x, z in rect]
    else:
        rect = [(-h[0], -h[1]), (h[0], -h[1]), (h[0], h[1]), (-h[0], h[1])]
        pts = [(x * s + px / 2, px / 2 - y * s) for x, y in rect]
    dr.polygon(pts, outline=(255, 60, 60), width=2)
    bar = 0.05 * s
    dr.line([(10, px - 14), (10 + bar, px - 14)], fill=(255, 255, 255), width=3)
    dr.text((10, px - 30), "5 cm", fill=(255, 255, 255))
    dr.text((8, 6), title, fill=(255, 255, 255))
    return im


def up_quarter_turns(c2w):
    """Clockwise quarter turns that make world +Y point up in the image (camera images are stored sideways)."""
    dx, dy = c2w[1, 0], -c2w[1, 1]
    best, score = 0, -dy
    for k in range(1, 4):
        dx, dy = -dy, dx
        if -dy > score:
            best, score = k, -dy
    return best


def rotate_point(u, v, w, h, k):
    for _ in range(k % 4):
        u, v, w, h = h - v, u, h, w
    return u, v


def photo_overlay(scan, frame, intr, box, focus=None, size=480):
    path = os.path.join(scan, frame["file_path"])
    if not os.path.isfile(path):
        return None
    img = Image.open(path).convert("RGB")
    W, H = img.size
    fx, fy, cx, cy = intr
    c2w = np.array(frame["transform_matrix"])
    w2c = np.linalg.inv(c2w)
    pc = corners(box) @ w2c[:3, :3].T + w2c[:3, 3]
    if (-pc[:, 2] <= 0.02).any():
        return None
    u = fx * pc[:, 0] / -pc[:, 2] + cx
    v = -fy * pc[:, 1] / -pc[:, 2] + cy
    k = up_quarter_turns(c2w)
    pts = [rotate_point(u[i], v[i], W, H, k) for i in range(8)]
    img = img.rotate(-90 * k, expand=True)  # PIL rotates counter-clockwise for positive angles
    s = size / max(img.size)
    img = img.resize((round(img.size[0] * s), round(img.size[1] * s)))
    dr = ImageDraw.Draw(img)
    for a, b in EDGES:
        dr.line([(pts[a][0] * s, pts[a][1] * s), (pts[b][0] * s, pts[b][1] * s)], fill=(255, 40, 40), width=2)
    if focus is not None:
        q = w2c[:3, :3] @ np.asarray(focus) + w2c[:3, 3]
        if -q[2] > 0.02:
            fu, fv = rotate_point(fx * q[0] / -q[2] + cx, -fy * q[1] / -q[2] + cy, W, H, k)
            dr.line([(fu * s - 6, fv * s), (fu * s + 6, fv * s)], fill=(255, 255, 255), width=2)
            dr.line([(fu * s, fv * s - 6), (fu * s, fv * s + 6)], fill=(255, 255, 255), width=2)
    dr.text((6, 4), os.path.basename(frame["file_path"]), fill=(255, 255, 0))
    return img


def pick_frames(frames, center, n=4):
    """Frames spread around the plant (azimuth), plus the most top-down one."""
    pos = np.array([np.array(f["transform_matrix"])[:3, 3] for f in frames])
    d = pos - center
    az = np.degrees(np.arctan2(d[:, 2], d[:, 0])) % 360
    el = np.degrees(np.arctan2(d[:, 1], np.hypot(d[:, 0], d[:, 2])))
    chosen = []
    for target in np.linspace(0, 360, n - 1, endpoint=False) + az[0]:
        diff = np.abs((az - target + 180) % 360 - 180) + 0.5 * np.abs(el - 30)
        chosen.append(int(np.argmin(diff)))
    chosen.append(int(np.argmax(el)))
    out = []
    for i in chosen:
        if i not in out:
            out.append(i)
    return out


def preview(path, scan, transforms, box, xyz, rgb, op, keep, focus=None):
    intr = (transforms["fl_x"], transforms["fl_y"], transforms["cx"], transforms["cy"])
    frames = transforms["frames"]
    chosen = pick_frames(frames, np.asarray(box["center"]))
    photos = [photo_overlay(scan, frames[i], intr, box, focus) for i in chosen]
    missing = [frames[i]["file_path"] for i, p in zip(chosen, photos) if p is None]
    if missing:
        print(f"  (preview: skipped {', '.join(missing)} - image missing or box behind the camera)")
    photos = [p for p in photos if p is not None]
    ext_big = max(0.6, 2.5 * max(box["size"]))
    ext_small = 1.25 * max(box["size"])
    near = np.all(np.abs(to_box(xyz, box)) < ext_big / 2, axis=1)
    renders = [
        ortho(xyz[near], rgb[near], op[near], box, "top", ext_big, title="before crop: top view (box in red)"),
        ortho(xyz[near], rgb[near], op[near], box, "side", ext_big, title="before crop: side view"),
        ortho(xyz[keep], rgb[keep], op[keep], box, "top", ext_small, title=f"after crop: top ({keep.sum():,} splats)"),
        ortho(xyz[keep], rgb[keep], op[keep], box, "side", ext_small, title="after crop: side"),
    ]
    pw = 420
    ph = max((p.size[1] for p in photos), default=0)
    cols = 4
    rows_p = math.ceil(len(photos) / cols)
    sheet = Image.new("RGB", (4 * 420, rows_p * ph + 420), (40, 40, 40))
    for i, p in enumerate(photos):
        sheet.paste(p, ((i % cols) * pw + (pw - p.size[0]) // 2, (i // cols) * ph))
    for i, r in enumerate(renders):
        sheet.paste(r, (i * 420, rows_p * ph))
    sheet.save(path, quality=88)


# ---------------------------------------------------------------------------------------------- PLY output

def write_ply(src, dst, keep, box, source):
    with open(src, "rb") as f:
        header = b""
        while True:
            line = f.readline()
            header += line
            if line.strip() == b"end_header":
                break
    lines = header.decode("ascii").splitlines()
    out = []
    for ln in lines:
        if ln.startswith("element vertex"):
            out.append(f"comment Cropped by SasyaMetric ({source}): box center {[round(v, 4) for v in box['center']]} "
                       f"size {[round(v, 4) for v in box['size']]} yaw_deg {round(box['yaw_deg'], 1)}")
            out.append(f"element vertex {int(keep.sum())}")
        else:
            out.append(ln)
    d, _ = read_ply(src)
    with open(dst, "wb") as f:
        f.write(("\n".join(out) + "\n").encode("ascii"))
        d[keep].tofile(f)


# ---------------------------------------------------------------------------------------------- main

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("ply")
    ap.add_argument("--scan", required=True, help="scan folder (scan.json, transforms.json, images/)")
    ap.add_argument("--box", help="crop_box.json (or a JSON with center/size/yaw_deg) to use instead of the cube")
    ap.add_argument("--size-mm", type=float, default=500.0, help="edge of the default cube in mm (500)")
    ap.add_argument("--fit", action="store_true", help="tight box around the object standing at the focus point")
    ap.add_argument("--margin", type=float, default=0.02, help="--fit margin around the object in metres (0.02)")
    ap.add_argument("--out", help="output folder (default: the model's folder)")
    ap.add_argument("--no-preview", action="store_true")
    a = ap.parse_args()

    d, _ = read_ply(a.ply)
    xyz = np.stack([d["x"], d["y"], d["z"]], axis=1).astype(np.float64)
    op = sigmoid(d["opacity"].astype(np.float64))
    meta = json.load(open(os.path.join(a.scan, "scan.json")))
    c = np.asarray(meta["scan_center"], dtype=np.float64)

    warns = []
    try:
        if a.box:
            j = json.load(open(a.box))
            box = j.get("box", j)
            source = "manual"
        elif a.fit:
            box, support_y, _ = suggest_box(xyz, op, c, a.margin)
            source = "fit"
        else:
            e = a.size_mm / 1000.0
            box = {"center": c.tolist(), "size": [e, e, e], "yaw_deg": 0.0}
            source = "default_cube"
    except ValueError as e:
        sys.exit(f"error: {e}")

    keep = inside(xyz, box)
    if not inside(c[None, :], box)[0]:
        warns.append(FOCUS_OUTSIDE)
    if source == "fit":
        warns += face_warnings(xyz, op, box, support_y)
    out_dir = a.out or os.path.dirname(os.path.abspath(a.ply))
    os.makedirs(out_dir, exist_ok=True)
    stem = os.path.splitext(os.path.basename(a.ply))[0]
    crop_path = os.path.join(out_dir, f"{stem}_crop.ply")
    write_ply(a.ply, crop_path, keep, box, source)

    info = {
        "frame": "ARCore world: metres, +Y up (gravity). Box axes: x', z' = world X, Z rotated by yaw_deg about +Y.",
        "box": {"center": [float(v) for v in box["center"]], "size": [float(v) for v in box["size"]],
                "yaw_deg": float(box["yaw_deg"])},  # full precision: reproduces the crop exactly
        "source": source,
        "focus_point": np.round(c, 4).tolist(),
        "splats_total": int(len(d)),
        "splats_in_box": int(keep.sum()),
        "opaque_splats_in_box": int((keep & (op > OPAQUE)).sum()),
        "model": os.path.basename(a.ply),
        "cropped_model": os.path.basename(crop_path),
        "warnings": warns,
    }
    with open(os.path.join(out_dir, "crop_box.json"), "w") as f:
        json.dump(info, f, indent=2)

    sz = np.asarray(box["size"]) * 100
    print(f"box ({source}): {sz[0]:.1f} x {sz[2]:.1f} cm footprint, {sz[1]:.1f} cm tall, yaw {box['yaw_deg']:.0f} deg")
    print(f"kept {keep.sum():,} of {len(d):,} splats ({keep.mean() * 100:.1f} %), "
          f"{info['opaque_splats_in_box']:,} of them opaque -> {crop_path}")
    for w in warns:
        print("WARNING:", w)
    if source == "fit" and not warns:
        print("no opaque splats just outside the box faces: nothing of the object appears to be cut off")
    if not a.no_preview:
        tj = os.path.join(a.scan, "transforms.json")
        if os.path.isfile(tj):
            p = os.path.join(out_dir, "crop_preview.jpg")
            preview(p, a.scan, json.load(open(tj)), box, xyz, dc_rgb(d), op, keep, focus=c)
            print(f"preview: {p}")


if __name__ == "__main__":
    main()
