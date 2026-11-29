#!/usr/bin/env python3
"""Bring the pre-rename phone screenshots up to date: PlantSplat -> SasyaMetric in the title bars and the About
header, and the 3-tab bottom bar (Scans | Help | About). Text is redrawn in Roboto (the phone's UI font), matched
to the original's size, position and colours. Writes raw/screens/<name>.png (originals kept in raw/screens_orig/)."""
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

RAW = Path(sys.argv[1] if len(sys.argv) > 1 else "raw/screens")
ROBOTO = "/usr/share/fonts/truetype/google-fonts/ofl/roboto/Roboto[wdth,wght].ttf"


def roboto(size, wght):
    f = ImageFont.truetype(ROBOTO, size)
    f.set_variation_by_axes([wght, 100])
    return f


def text_box(a, box, thr=110):
    """Bounding box of bright (text) pixels inside box=(x0,y0,x1,y1) of array a."""
    x0, y0, x1, y1 = box
    sub = a[y0:y1, x0:x1].astype(int)
    lum = sub.mean(axis=2)
    ys, xs = np.where(lum > thr)
    return x0 + xs.min(), y0 + ys.min(), x0 + xs.max() + 1, y0 + ys.max() + 1


def colours(a, box, thr=110):
    x0, y0, x1, y1 = box
    sub = a[y0:y1, x0:x1].reshape(-1, 3).astype(int)
    lum = sub.mean(axis=1)
    bg = np.median(sub[lum < 60], axis=0)
    fg = np.median(sub[lum >= np.percentile(lum, 98)], axis=0)
    return tuple(int(v) for v in bg), tuple(int(v) for v in fg)


def replace_text(img, region, old, new, wght, thr=110):
    """Find the old text in region, fit Roboto to its width, paint over it and draw the new text."""
    a = np.asarray(img)
    x0, y0, x1, y1 = text_box(a, region, thr)
    bg, fg = colours(a, (x0 - 6, y0 - 6, x1 + 6, y1 + 6), thr)
    # font size whose rendering of the old text has the same ink width
    best = None
    for s in np.arange(30, 90, 0.25):
        f = roboto(float(s), wght)
        bx = f.getbbox(old, anchor="ls")
        if best is None or abs((bx[2] - bx[0]) - (x1 - x0)) < best[0]:
            best = (abs((bx[2] - bx[0]) - (x1 - x0)), f, bx)
    _, f, bx = best
    baseline = y0 - bx[1]
    left = x0 - bx[0]
    d = ImageDraw.Draw(img)
    nb = f.getbbox(new, anchor="ls")
    d.rectangle((x0 - 4, y0 - 6, max(x1, left + nb[2]) + 6, y1 + 8), fill=bg)
    d.text((left, baseline), new, font=f, fill=fg, anchor="ls")
    return f.size


def bottom_bar(img, selected):
    """Re-lay the 2-item bar (Scans | About) as 3 items (Scans | Help | About)."""
    a = np.asarray(img)
    W = img.width
    top, bot = 2170, 2330                       # item area (above the gesture handle)
    bg = tuple(int(v) for v in np.median(a[top:bot, 400:680].reshape(-1, 3), axis=0))
    scans = img.crop((W // 4 - 150, top, W // 4 + 150, bot))
    about = img.crop((3 * W // 4 - 150, top, 3 * W // 4 + 150, bot))
    # label colour / size of an unselected item, to draw "Help"
    un = about if selected == "scans" else scans
    un_label = "About" if selected == "scans" else "Scans"
    ua = np.asarray(un)
    lx0, ly0, lx1, ly1 = text_box(ua, (0, 85, 300, 160), 100)
    _, lfg = colours(ua, (lx0 - 4, ly0 - 4, lx1 + 4, ly1 + 4), 100)
    best = None
    for s in np.arange(22, 46, 0.25):
        f = roboto(float(s), 500)
        bx = f.getbbox(un_label, anchor="ls")
        if best is None or abs((bx[2] - bx[0]) - (lx1 - lx0)) < best[0]:
            best = (abs((bx[2] - bx[0]) - (lx1 - lx0)), f, bx)
    _, lf, lbx = best
    label_base = top + ly0 - lbx[1]
    d = ImageDraw.Draw(img)
    d.rectangle((0, top, W, bot), fill=bg)
    img.paste(scans, (W // 6 - 150, top))
    img.paste(about, (5 * W // 6 - 150, top))
    # Help: bold "?" icon + label, unselected colours
    icon_f = roboto(46.0, 700)
    d.text((W // 2, top + 66), "?", font=icon_f, fill=lfg, anchor="mm")
    d.text((W // 2, label_base), "Help", font=lf, fill=lfg, anchor="ms")


def main():
    jobs = {
        "01_home": [((0, 200, 1080, 320), "PlantSplat — 3D plant phenotyping", "SasyaMetric — 3D plant phenotyping", 400)],
        "02_about": [((0, 200, 1080, 320), "About PlantSplat", "About SasyaMetric", 400),
                     ((60, 420, 900, 500), "PlantSplat", "SasyaMetric", 600),
                     ((400, 585, 900, 640), "0.5.2 (build 13)", "0.6.0 (build 16)", 400)],
        "03_about_more": [((0, 200, 1080, 320), "About PlantSplat", "About SasyaMetric", 400)],
    }
    selected = {"01_home": "scans", "02_about": "about", "03_about_more": "about"}
    for name, reps in jobs.items():
        src = RAW / f"{name}.png"
        orig = RAW.parent / "screens_orig" / f"{name}.png"
        if not orig.exists():
            orig.parent.mkdir(exist_ok=True)
            src.rename(orig)
        img = Image.open(orig).convert("RGB")
        for region, old, new, w in reps:
            s = replace_text(img, region, old, new, w)
            print(name, repr(new), "font", round(s, 2))
        bottom_bar(img, selected[name])
        img.save(src)


if __name__ == "__main__":
    main()
