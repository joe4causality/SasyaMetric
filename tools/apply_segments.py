#!/usr/bin/env python3
"""Re-label a splat model on the PC from the phone's segments.json (boxes and lasso outlines).

Reproduces the app's rule exactly: each splat belongs to the newest segment whose selection contains its centre.
Selection = inside the box (if any), then each lasso step in order (add / remove / keep_inside), where a point is
inside an outline if its projection with that step's camera falls inside the polygon (even-odd rule), at any depth.
A box limits the segment: outlines only act inside it (app v0.5.0; v0.4.1 let Add reach outside the box).

Labels are computed on the model the boxes and outlines were made on (segments.json "labelled_model", in the ARCore
frame). With --write, one PLY per segment is cut from the source model (default: segments.json "source_model").

  python3 tools/apply_segments.py data/results/<scan>/app_<run>/              # counts vs. the phone
  python3 tools/apply_segments.py data/results/<scan>/app_<run>/ --write out/  # also write the segment PLYs
"""
import argparse
import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import crop_model  # noqa: E402
from ply_info import read_ply  # noqa: E402


def in_box(xyz, box):
    return crop_model.inside(xyz, box)  # same box test as the crop tool (matches the phone's crops exactly)


def even_odd(px, py, poly):
    inside = np.zeros(len(px), bool)
    x, y = poly[:, 0], poly[:, 1]
    j = len(poly) - 1
    for i in range(len(poly)):
        with np.errstate(divide="ignore", invalid="ignore"):
            hit = ((y[i] > py) != (y[j] > py)) & (px < (x[j] - x[i]) * (py - y[i]) / (y[j] - y[i]) + x[i])
        inside ^= hit
        j = i
    return inside


def in_lasso(xyz, op):
    v = np.array(op["view_row_major"], float)
    c = xyz @ v[:3, :3].T + v[:3, 3]
    front = c[:, 2] < -1e-6
    z = np.where(front, -c[:, 2], 1.0)
    px = op["width"] / 2 + op["focal_px"] * c[:, 0] / z
    py = op["height"] / 2 - op["focal_px"] * c[:, 1] / z
    # the app compares in float32 screen pixels
    poly = np.array(op["polygon_px"], np.float32)
    return front & even_odd(px.astype(np.float32), py.astype(np.float32), poly)


def selects(xyz, seg):
    box = in_box(xyz, seg["box"]) if seg.get("box") else None
    sel = box.copy() if box is not None else np.zeros(len(xyz), bool)
    for op in seg.get("lasso", []):
        inside = in_lasso(xyz, op)
        if op["mode"] == "add":
            sel |= inside
        elif op["mode"] == "remove":
            sel &= ~inside
        else:  # keep_inside
            sel &= inside
    return sel if box is None else sel & box  # a box limits the segment


def labels_for(xyz, segments):
    labels = np.full(len(xyz), -1, int)
    for k, seg in enumerate(segments):  # later segments overwrite: newest wins
        labels[selects(xyz, seg)] = k
    return labels


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("run_dir", help="folder with segments.json and the models (as pulled by pull_model.sh)")
    ap.add_argument("--write", metavar="DIR", help="write one PLY per segment into DIR")
    ap.add_argument("--source", help="model to cut the segment PLYs from (default: segments.json source_model)")
    a = ap.parse_args()
    info = json.load(open(os.path.join(a.run_dir, "segments.json")))
    data, _ = read_ply(os.path.join(a.run_dir, info["labelled_model"]))
    xyz = np.stack([data["x"], data["y"], data["z"]], 1).astype(float)
    labels = labels_for(xyz, info["segments"])
    ok = True
    for k, seg in enumerate(info["segments"]):
        n = int((labels == k).sum())
        same = "same as the phone" if n == seg["splats"] else f"PHONE SAID {seg['splats']:,}"
        ok &= n == seg["splats"]
        print(f"{seg['name']:24s} {seg.get('kind', 'box'):10s} {n:8,d} splats ({same})")
    print(f"unassigned {int((labels < 0).sum()):,} of {len(labels):,}")
    if a.write:
        os.makedirs(a.write, exist_ok=True)
        src_path = a.source or os.path.join(a.run_dir, info["source_model"])
        src, header = read_ply(src_path)
        if len(src) != len(labels):
            sys.exit(f"{src_path} has {len(src):,} splats, the labelled model {len(labels):,}")
        props = list(src.dtype.names)
        for k, seg in enumerate(info["segments"]):
            part = src[labels == k]
            out = os.path.join(a.write, seg.get("file") or f"seg_{k + 1:02d}.ply")
            with open(out, "wb") as f:
                f.write(b"ply\nformat binary_little_endian 1.0\n")
                f.write(f"comment SasyaMetric segment (PC): {seg['name']}\n".encode())
                f.write(f"element vertex {len(part)}\n".encode())
                for p in props:
                    f.write(f"property float {p}\n".encode())
                f.write(b"end_header\n")
                f.write(part.astype([(p, "<f4") for p in props]).tobytes())
            print("wrote", out, len(part))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
