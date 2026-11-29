"""Phone screenshots (PNG) and screen recordings (MP4) -> page assets (JPEG stills, JPEG frame sequences at 30 fps)."""
import glob, json, os, subprocess, sys
from PIL import Image
ROOT = "/home/claude/video"; RAW = ROOT + "/raw"
os.makedirs(ROOT + "/assets/screens", exist_ok=True); os.makedirs(ROOT + "/assets/clips", exist_ok=True)
shots, clips = [], {}
for f in sorted(glob.glob(RAW + "/screens/*.png")):
    name = os.path.basename(f)[:-4]
    out = f"{ROOT}/assets/screens/{name}.jpg"
    if not os.path.exists(out) or os.path.getmtime(out) < os.path.getmtime(f):
        Image.open(f).convert("RGB").save(out, quality=90)
    shots.append(name)
for f in sorted(glob.glob(RAW + "/clips/*.mp4")):
    name = os.path.basename(f)[:-4]
    d = f"{ROOT}/assets/clips/{name}"
    if not os.path.isdir(d) or os.path.getmtime(d) < os.path.getmtime(f):
        os.makedirs(d, exist_ok=True)
        for old in glob.glob(d + "/*.jpg"): os.remove(old)
        subprocess.run(["ffmpeg", "-v", "error", "-i", f, "-vf", "fps=30,scale=540:1212", "-q:v", "3", "-start_number", "0", d + "/%04d.jpg"], check=True)
    clips[name] = len(glob.glob(d + "/*.jpg"))
json.dump({"shots": shots, "clips": clips}, open(ROOT + "/assets/screens/manifest.json", "w"), indent=1)
print(len(shots), "shots;", clips)
