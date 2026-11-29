#!/usr/bin/env python3
"""Google Play store graphics for SasyaMetric: feature graphic (1024x500) and framed phone screenshots (1080x1920).

Uses real phone screenshots (tools/capture_screens.sh) and the icon design (tools/icon). Rendered with headless
Chromium so the Inter fonts and the SVG icon render exactly.
  python3 make_graphics.py <screens dir> <icon fg svg> <fonts dir> <out dir>
"""
import base64
import sys
from pathlib import Path

from PIL import Image
from playwright.sync_api import sync_playwright

SCREENS, ICON_SVG, FONTS, OUT = (Path(a) for a in sys.argv[1:5])
OUT.mkdir(parents=True, exist_ok=True)

SHOTS = [  # file, caption (two lines), small line
    ("04_capture_ready", "Capture a plant<br>in three slow loops", "ARCore tracks every frame · under 2 minutes"),
    ("08_train_card", "Train the 3D model<br>on the phone", "3D Gaussian splatting · no cloud, no upload"),
    ("16_viewer_scaled", "Scale to real units<br>from two points", "Tap a ruler's ends, type the distance in mm"),
    ("20_seg_lasso", "Segment with<br>boxes and lassos", "Draw on the 3D view, in any direction"),
    ("s19b_seg_iso", "One segment per plant,<br>with categories", "Crop, weed, pot … reuse or add categories"),
    ("22_traits_top", "Traits per category", "Height · volume · surface area · convex hull · leaf area"),
    ("23_traits_card", "Traits per segment", "Exported as CSV, JSON and 3D meshes"),
]


def font_css():
    faces = []
    for name, fam, w in [("Inter-Regular", "Inter", 400), ("Inter-Medium", "Inter", 500), ("Inter-SemiBold", "Inter", 600),
                         ("InterDisplay-Bold", "InterDisplay", 700), ("InterDisplay-ExtraBold", "InterDisplay", 800)]:
        b64 = base64.b64encode((FONTS / f"{name}.otf").read_bytes()).decode()
        faces.append(f"@font-face{{font-family:{fam};font-weight:{w};src:url(data:font/otf;base64,{b64})}}")
    return "".join(faces)


def img_uri(p):
    return "data:image/jpeg;base64," + base64.b64encode(Path(p).read_bytes()).decode()


BG = "radial-gradient(120% 90% at 30% 20%, #FFFBF0 0%, #F3E9D2 60%, #E9DBBA 100%)"
INK = "#1F3B2C"
ACCENT = "#5E8F2E"


def screenshot_html(shot, cap, sub, k, n):
    return f"""<html><head><style>{font_css()}
body{{margin:0;width:1080px;height:1920px;overflow:hidden;background:{BG};font-family:Inter}}
.cap{{position:absolute;left:0;right:0;top:118px;text-align:center;font-family:InterDisplay;font-weight:800;
 font-size:76px;line-height:1.08;color:{INK};letter-spacing:-1px}}
.sub{{position:absolute;left:0;right:0;top:330px;text-align:center;font-weight:500;font-size:34px;color:{ACCENT}}}
.phone{{position:absolute;left:50%;top:430px;transform:translateX(-50%);width:700px;height:1571px;border-radius:78px;
 background:#101412;padding:22px;box-sizing:content-box;box-shadow:0 40px 90px rgba(40,50,30,.35)}}
.phone img{{width:700px;height:1571px;border-radius:58px;display:block}}
.dots{{position:absolute;right:56px;top:56px;font-weight:600;font-size:26px;color:#8A7A55}}
</style></head><body>
<div class="cap">{cap}</div><div class="sub">{sub}</div>
<div class="phone"><img src="{img_uri(SCREENS / (shot + '.jpg'))}"></div>
<div class="dots">{k}/{n}</div>
</body></html>"""


def feature_html(icon_svg):
    return f"""<html><head><style>{font_css()}
body{{margin:0;width:1024px;height:500px;overflow:hidden;background:{BG};font-family:Inter;position:relative}}
.icon{{position:absolute;left:-75px;top:-70px;width:640px;height:640px}}
.icon svg{{width:640px;height:640px}}
.t{{position:absolute;left:452px;top:122px;font-family:InterDisplay;font-weight:800;font-size:86px;color:{INK};letter-spacing:-2px}}
.s{{position:absolute;left:456px;top:232px;font-weight:600;font-size:29px;color:{ACCENT};white-space:nowrap}}
.l{{position:absolute;left:456px;top:290px;font-weight:500;font-size:21px;color:#5A5440;line-height:1.55;white-space:nowrap}}
</style></head><body>
<div class="icon">{icon_svg}</div>
<div class="t">SasyaMetric</div>
<div class="s">3D plant phenotyping on your phone</div>
<div class="l">Capture · reconstruct · scale · segment · measure<br>All on the device. No cloud, no upload.</div>
</body></html>"""


def main():
    with sync_playwright() as p:
        b = p.chromium.launch()
        pg = b.new_page(viewport={"width": 1080, "height": 1920})
        for k, (shot, cap, sub) in enumerate(SHOTS, 1):
            pg.set_content(screenshot_html(shot, cap, sub, k, len(SHOTS)))
            pg.wait_for_timeout(150)
            tmp = OUT / f".s{k}.png"
            pg.screenshot(path=str(tmp), clip={"x": 0, "y": 0, "width": 1080, "height": 1920})
            Image.open(tmp).convert("RGB").save(OUT / f"phone_{k:02d}_{shot}.png", optimize=True)
            tmp.unlink()
        pg.set_viewport_size({"width": 1024, "height": 500})
        svg = ICON_SVG.read_text()
        pg.set_content(feature_html(svg))
        pg.wait_for_timeout(300)
        tmp = OUT / ".fg.png"
        pg.screenshot(path=str(tmp), clip={"x": 0, "y": 0, "width": 1024, "height": 500})
        Image.open(tmp).convert("RGB").save(OUT / "feature_graphic_1024x500.png", optimize=True)
        tmp.unlink()
        b.close()
    print("written to", OUT)


if __name__ == "__main__":
    main()
