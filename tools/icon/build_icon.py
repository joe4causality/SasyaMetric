#!/usr/bin/env python3
"""Build the SasyaMetric launcher icon (design B "Harvest Fan", grapes in the eye) into the Android project.

Writes, under android/app/src/main/res:
  mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher_{foreground,background,monochrome}.png  (adaptive-icon layers, 108 dp)
  mipmap-anydpi-v26/ic_launcher.xml, ic_launcher_round.xml
  drawable-nodpi/sasyametric_logo.png  (round logo for the About tab)
and docs/icon/ (512 px icon + SVG sources).
Needs: python3 with Pillow and Playwright (Chromium).   Usage: python3 tools/icon/build_icon.py [project root]
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

sys.path.insert(0, str(Path(__file__).parent))
import feather  # noqa: E402

ROOT = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parents[2])
RES = ROOT / "android/app/src/main/res"
DOCS = ROOT / "docs/icon"
W = feather.W
VIS = round(W * 72 / 108)
DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}


def render(svgs):
    out = {}
    with sync_playwright() as p:
        b = p.chromium.launch()
        pg = b.new_page(viewport={"width": W, "height": W})
        for name, svg in svgs.items():
            pg.set_content(f'<html><body style="margin:0;background:transparent">{svg}</body></html>')
            tmp = DOCS / f".{name}.png"
            pg.screenshot(path=str(tmp), omit_background=True, clip={"x": 0, "y": 0, "width": W, "height": W})
            out[name] = Image.open(tmp).convert("RGBA")
            out[name].load()
            tmp.unlink()
        b.close()
    return out


def main():
    DOCS.mkdir(parents=True, exist_ok=True)
    svgs = {k: feather.concept_b(k) for k in ("full", "fg", "bg", "mono")}
    for k, s in svgs.items():
        (DOCS / f"sasyametric_icon_{k}.svg").write_text(s)
    img = render(svgs)
    layer = {"foreground": img["fg"], "background": img["bg"], "monochrome": img["mono"]}
    for dens, px in DENSITIES.items():
        d = RES / f"mipmap-{dens}"
        d.mkdir(parents=True, exist_ok=True)
        for name, im in layer.items():
            im.resize((px, px), Image.LANCZOS).save(d / f"ic_launcher_{name}.png", optimize=True)
    xml = ('<?xml version="1.0" encoding="utf-8"?>\n'
           '<!-- SasyaMetric: one peacock feather made of crops (tools/icon/build_icon.py). -->\n'
           '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
           '    <background android:drawable="@mipmap/ic_launcher_background" />\n'
           '    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
           '    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />\n'
           '</adaptive-icon>\n')
    any_ = RES / "mipmap-anydpi-v26"
    any_.mkdir(parents=True, exist_ok=True)
    (any_ / "ic_launcher.xml").write_text(xml)
    (any_ / "ic_launcher_round.xml").write_text(xml)
    # visible part, square and round
    o = (W - VIS) // 2
    vis = img["full"].crop((o, o, o + VIS, o + VIS))
    vis.resize((512, 512), Image.LANCZOS).save(DOCS / "sasyametric_icon_512.png", optimize=True)
    big = vis.resize((1536, 1536), Image.LANCZOS)
    m = Image.new("L", big.size, 0)
    ImageDraw.Draw(m).ellipse((0, 0, big.size[0] - 1, big.size[1] - 1), fill=255)
    big.putalpha(m)
    (RES / "drawable-nodpi").mkdir(parents=True, exist_ok=True)
    big.resize((384, 384), Image.LANCZOS).save(RES / "drawable-nodpi/sasyametric_logo.png", optimize=True)
    mono_preview = Image.new("RGBA", (W, W), (32, 48, 40, 255))
    mono_preview.alpha_composite(img["mono"])
    mono_preview.crop((o, o, o + VIS, o + VIS)).resize((256, 256), Image.LANCZOS).save(DOCS / "sasyametric_icon_themed_preview.png")
    print("icon written to", RES, "and", DOCS)


if __name__ == "__main__":
    main()
