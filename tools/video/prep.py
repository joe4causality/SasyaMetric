"""Real PlantSplat data -> compact binary assets for the video page (all in the scaled frame: metres, origin = focus, +Y up)."""
import json, sys, os, numpy as np
sys.path.insert(0, "/mnt/user-data/outputs/p/tools")
from ply_info import read_ply, sigmoid
import apply_segments
from PIL import Image
from scipy.spatial import ConvexHull

D = "/mnt/user-data/uploads/3D_reconstn_plant_morphological_trait_mobile_app/data/results/scan_20261123_225517/app_20261124_004218"
S = "/mnt/user-data/uploads/3D_reconstn_plant_morphological_trait_mobile_app/data/scans/scan_20261123_225517"
A = "/home/claude/video/assets"
scale = json.load(open(D + "/scale.json")); s = scale["scale"]; pivot = np.array(scale["pivot"])
C0 = 0.28209479177387814

def splats(path, to_scaled):
    d, _ = read_ply(path)
    pos = np.stack([d["x"], d["y"], d["z"]], 1).astype(float)
    q = np.stack([d["rot_0"], d["rot_1"], d["rot_2"], d["rot_3"]], 1).astype(float)
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    w, x, y, z = q.T
    R = np.stack([1-2*(y*y+z*z), 2*(x*y-w*z), 2*(x*z+w*y), 2*(x*y+w*z), 1-2*(x*x+z*z), 2*(y*z-w*x),
                  2*(x*z-w*y), 2*(y*z+w*x), 1-2*(x*x+y*y)], 1).reshape(-1, 3, 3)
    v = np.exp(2 * np.stack([d["scale_0"], d["scale_1"], d["scale_2"]], 1).astype(float))
    cov = np.einsum("nij,nj,nkj->nik", R, v, R)
    if to_scaled:
        pos = s * (pos - pivot); cov = cov * s * s
    rgb = np.clip(0.5 + C0 * np.stack([d["f_dc_0"], d["f_dc_1"], d["f_dc_2"]], 1), 0, 1)
    a = sigmoid(d["opacity"].astype(float))
    c6 = cov[:, [0, 0, 0, 1, 1, 2], [0, 1, 2, 1, 2, 2]]
    return np.concatenate([pos, c6, rgb, a[:, None]], 1).astype(np.float32)

crop = splats(D + "/splat_6000_crop_scaled.ply", False)   # already scaled
crop.tofile(A + "/crop.bin")
# segment labels on the crop (segments.json, v0.5 rule): 1 = plant, 2 = pot
seg = json.load(open(D + "/segments.json"))
dl, _ = read_ply(D + "/splat_6000_crop.ply")
xyz = np.stack([dl["x"], dl["y"], dl["z"]], 1).astype(float)
lab = apply_segments.labels_for(xyz, seg["segments"]) + 1
lab.astype(np.uint8).tofile(A + "/crop_labels.bin")
full = splats(D + "/splat_6000.ply", True)
full.tofile(A + "/full.bin")
print("crop", crop.shape, "labels", np.bincount(lab), "full", full.shape)

# meshes (scaled frame already) with vertex normals
def mesh(path, name):
    b = open(path, "rb").read(); e = b.index(b"end_header\n") + 11; hdr = b[:e].decode()
    nv = int(hdr.split("element vertex ")[1].split()[0]); nf = int(hdr.split("element face ")[1].split()[0])
    v = np.frombuffer(b, "<f4", nv * 3, e).reshape(-1, 3).astype(np.float32)
    f = np.frombuffer(b, np.dtype([("n", "u1"), ("i", "<i4", 3)]), nf, e + nv * 12)["i"].astype(np.uint32)
    n = np.zeros_like(v); t = v[f]; fn = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])
    for k in range(3): np.add.at(n, f[:, k], fn)
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
    np.concatenate([v, n], 1).astype(np.float32).tofile(f"{A}/{name}_v.bin"); f.tofile(f"{A}/{name}_f.bin")
    return v, f
pv, pf = mesh(D + "/mesh_01_test_plant_1.ply", "plantmesh")
mesh(D + "/mesh_02_test_pot_1.ply", "potmesh")
h = ConvexHull(pv)
edges = set()
for tri in h.simplices:
    for a_, b_ in ((tri[0], tri[1]), (tri[1], tri[2]), (tri[2], tri[0])):
        edges.add((min(a_, b_), max(a_, b_)))
hull_pts = pv[np.array(sorted(edges)).ravel()].astype(np.float32)
hull_pts.tofile(A + "/hull_lines.bin")
print("plant mesh", pv.shape, pf.shape, "hull edges", len(edges), "hull vol cm3", h.volume * 1e6)

# camera path (transforms.json: OpenGL camera axes, ARCore frame) -> scaled frame
t = json.load(open(S + "/transforms.json"))
cams = []
for fr in t["frames"]:
    M = np.array(fr["transform_matrix"])
    p = s * (M[:3, 3] - pivot)
    cams.append([*p, *M[:3, 0], *M[:3, 1], *(-M[:3, 2])])  # pos, right, up, forward
np.array(cams, np.float32).tofile(A + "/cams.bin")
# sparse ARCore points
lines = open(S + "/points3D.ply").read().split("end_header")[1].split("\n")
arr = np.array([[float(v) for v in l.split()] for l in lines if l.strip()])
pp = s * (arr[:, :3] - pivot)
cols = arr[:, 3:6] / 255.0 if arr.shape[1] >= 6 else np.full((len(pp), 3), 0.8)
np.concatenate([pp, cols], 1).astype(np.float32).tofile(A + "/points.bin")
print("cams", len(cams), "points", len(pp))

# photos
os.makedirs(A + "/photos", exist_ok=True)
for k in [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200, 220, 240, 260, 280, 299]:
    Image.open(f"{S}/images/frame_{k:05d}.jpg").resize((768, 432), Image.LANCZOS).save(f"{A}/photos/{k:03d}.jpg", quality=90)

# reference points (ruler), crop box, segment boxes, traits
ref = scale["references"][0]
box = json.load(open(D + "/crop_box.json"))["box"]
def box_scaled(b):
    return {"center": (s * (np.array(b["center"]) - pivot)).tolist(), "size": (np.array(b["size"]) * s).tolist(), "yaw_deg": b["yaw_deg"]}
info = {
    "scale": s,
    "ruler": {"a": (s * (np.array(ref["a"]) - pivot)).tolist(), "b": (s * (np.array(ref["b"]) - pivot)).tolist(),
              "model_mm": ref["model_mm"], "real_mm": ref["real_mm"]},
    "crop_box": box_scaled(box),
    "segments": [{"name": g["name"], "category": g["category"], "color": g["color"], "box": box_scaled(g["box"]) if g.get("box") else None}
                 for g in seg["segments"]],
    "traits": json.load(open(D + "/traits.json")),
    "train": json.load(open(D + "/train.json")),
    "scan": json.load(open(S + "/scan.json")),
    "counts": {"crop": int(len(crop)), "full": int(len(full))},
}
json.dump(info, open(A + "/info.json", "w"), indent=1)
print(json.dumps({k: info[k] for k in ("ruler", "crop_box", "segments")}, indent=1)[:1500])
print(info["train"])
