#!/usr/bin/env python3
"""SasyaMetric icon concepts: one male peacock feather made of crops.

Canvas = one Android adaptive-icon layer (108 dp) at 1024 px. Launchers show the middle 72 dp (683 px);
keep key shapes inside the 66 dp safe circle (626 px). The feather is drawn in its own frame
(eye centre at 0,0, tip up, y down) and placed with one transform.
"""
import math
import random

W = 1024


def f(v):
    return f"{v:.1f}"


def smooth(pts, closed=True):
    """Catmull-Rom spline through pts as an SVG path."""
    n = len(pts)
    d = f"M{f(pts[0][0])},{f(pts[0][1])}"
    for i in range(n if closed else n - 1):
        p0 = pts[(i - 1) % n] if (closed or i > 0) else pts[0]
        p1, p2 = pts[i], pts[(i + 1) % n]
        p3 = pts[(i + 2) % n] if (closed or i + 2 < n) else pts[-1]
        c1 = (p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6)
        c2 = (p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6)
        d += f"C{f(c1[0])},{f(c1[1])} {f(c2[0])},{f(c2[1])} {f(p2[0])},{f(p2[1])}"
    return d + ("Z" if closed else "")


def poly(pts):
    return "M" + " L".join(f"{f(x)},{f(y)}" for x, y in pts) + "Z"


# ---------------------------------------------------------------- feather geometry (local frame)
VTOP, VBOT, VRX = -232.0, 430.0, 178.0   # vane (the feather's broad part around the eye)


def vane_hw(y):
    u = (y - VTOP) / (VBOT - VTOP)
    if u <= 0 or u >= 1:
        return 0.0
    return VRX * math.sin(math.pi * u ** 0.62) ** 0.8


def vane_outline(n=90):
    right = [(vane_hw(VTOP + (VBOT - VTOP) * i / n), VTOP + (VBOT - VTOP) * i / n) for i in range(n + 1)]
    left = [(-x, y) for x, y in reversed(right)]
    return right + left[1:-1]


def rachis_x(y):
    return -0.000060 * (y + 250) ** 2 * (1 if y > -250 else 0)


def egg(rx, ry, dy=0.0, k=0.10, n=96):
    pts = []
    for i in range(n):
        t = 2 * math.pi * i / n
        pts.append((rx * math.sin(t) * (1 + k * math.cos(t)), dy - ry * math.cos(t)))
    return pts


def ring_positions(rx, ry, dy, spacing, k=0.10, phase=0.0):
    """Evenly spaced points (x, y, tangent angle in degrees) along an egg curve."""
    dense = egg(rx, ry, dy, k, 1440)
    dense.append(dense[0])
    seg = [math.dist(dense[i], dense[i + 1]) for i in range(len(dense) - 1)]
    total = sum(seg)
    count = max(6, int(total / spacing))
    step = total / count
    out, acc, j = [], 0.0, 0
    for c in range(count):
        target = (c + phase) * step
        while j < len(seg) - 1 and acc + seg[j] < target:
            acc += seg[j]
            j += 1
        u = (target - acc) / seg[j] if seg[j] else 0
        a, b = dense[j], dense[j + 1]
        x, y = a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u
        out.append((x, y, math.degrees(math.atan2(b[1] - a[1], b[0] - a[0]))))
    return out


# eye rings, outermost first: (rx, ry, dy)
RINGS = [(152, 188, 0), (124, 154, -5), (100, 125, -10), (78, 99, -15), (56, 72, -19)]


# ---------------------------------------------------------------- small crop shapes (drawn at the origin, along +x)
def grain_path(L, Wd, n=12):
    """Almond / cereal grain outline, long axis on x."""
    top, bot = [], []
    for i in range(n + 1):
        s = -1 + 2 * i / n
        x = s * L / 2
        y = Wd / 2 * (1 - s * s) ** 0.55
        top.append((x, -y))
        bot.append((x, y))
    return poly(top + list(reversed(bot))[1:-1])


def g(x, y, ang, body, scale=1.0):
    return f'<g transform="translate({f(x)},{f(y)}) rotate({f(ang)}) scale({scale:.3f})">{body}</g>'


def wheat_grain(L, Wd, fill="#E4B64A", crease="#A8761C", hi="#F6DC8E"):
    return (f'<path d="{grain_path(L, Wd)}" fill="{fill}"/>'
            f'<path d="M{f(-L * 0.36)},0 Q0,{f(Wd * 0.10)} {f(L * 0.36)},0" stroke="{crease}" stroke-width="{f(Wd * 0.12)}" fill="none" stroke-linecap="round"/>'
            f'<path d="{grain_path(L * 0.55, Wd * 0.28)}" transform="translate({f(-L * 0.08)},{f(-Wd * 0.22)})" fill="{hi}" opacity="0.55"/>')


def round_seed(r, fill, dark, hi="#FFFFFF", hilum=None):
    s = f'<circle r="{f(r)}" fill="{fill}"/><circle r="{f(r)}" fill="none" stroke="{dark}" stroke-width="{f(r * 0.14)}" opacity="0.45"/>'
    s += f'<circle cx="{f(-r * 0.32)}" cy="{f(-r * 0.32)}" r="{f(r * 0.28)}" fill="{hi}" opacity="0.45"/>'
    if hilum:
        s += f'<ellipse cx="{f(r * 0.30)}" cy="{f(r * 0.30)}" rx="{f(r * 0.22)}" ry="{f(r * 0.12)}" fill="{hilum}" opacity="0.8"/>'
    return s


def bean(rx, ry, fill, dark, hilum="#F4F1DE"):
    return (f'<ellipse rx="{f(rx)}" ry="{f(ry)}" fill="{fill}"/>'
            f'<ellipse rx="{f(rx)}" ry="{f(ry)}" fill="none" stroke="{dark}" stroke-width="{f(ry * 0.16)}" opacity="0.5"/>'
            f'<ellipse cy="{f(ry * 0.45)}" rx="{f(rx * 0.32)}" ry="{f(ry * 0.13)}" fill="{hilum}" opacity="0.85"/>'
            f'<ellipse cx="{f(-rx * 0.35)}" cy="{f(-ry * 0.38)}" rx="{f(rx * 0.30)}" ry="{f(ry * 0.20)}" fill="#FFFFFF" opacity="0.35"/>')


def kernel(w, h, fill, dark):
    """Maize kernel: rounded, slightly wedge-shaped."""
    return (f'<path d="M{f(-w / 2)},{f(-h * 0.45)} Q0,{f(-h * 0.62)} {f(w / 2)},{f(-h * 0.45)} L{f(w * 0.36)},{f(h / 2)} '
            f'Q0,{f(h * 0.58)} {f(-w * 0.36)},{f(h / 2)} Z" fill="{fill}" stroke="{dark}" stroke-width="{f(w * 0.08)}" stroke-opacity="0.5"/>'
            f'<ellipse cx="{f(-w * 0.12)}" cy="{f(-h * 0.18)}" rx="{f(w * 0.16)}" ry="{f(h * 0.16)}" fill="#FFFFFF" opacity="0.4"/>')


def blade(base, tip, width, bend, fill, opacity=1.0, n=16, vein=None):
    """Grass / cereal leaf blade from base to tip; bend = sideways bow (px)."""
    bx, by = base
    tx, ty = tip
    mx, my = (bx + tx) / 2, (by + ty) / 2
    L = math.dist(base, tip) or 1
    nx, ny = -(ty - by) / L, (tx - bx) / L
    cx, cy = mx + nx * bend, my + ny * bend
    left, right, mid = [], [], []
    for i in range(n + 1):
        s = i / n
        x = (1 - s) ** 2 * bx + 2 * (1 - s) * s * cx + s * s * tx
        y = (1 - s) ** 2 * by + 2 * (1 - s) * s * cy + s * s * ty
        dx = 2 * (1 - s) * (cx - bx) + 2 * s * (tx - cx)
        dy = 2 * (1 - s) * (cy - by) + 2 * s * (ty - cy)
        dl = math.hypot(dx, dy) or 1
        px, py = -dy / dl, dx / dl
        w = width / 2 * (math.sin(math.pi * min(1, s ** 0.75)) ** 0.7 if s < 1 else 0) + width * 0.06 * (1 - s)
        left.append((x + px * w, y + py * w))
        right.append((x - px * w, y - py * w))
        mid.append((x, y))
    d = poly(left + list(reversed(right)))
    out = f'<path d="{d}" fill="{fill}" opacity="{opacity:.2f}"/>'
    if vein:
        out += f'<path d="{smooth(mid[1:-2], closed=False)}" stroke="{vein}" stroke-width="{f(max(1.2, width * 0.08))}" fill="none" opacity="0.6"/>'
    return out


def eggplant(scale=1.0, body=("#4A3796", "#1C1450"), calyx="#3E8E3A", calyx_dark="#2A6B2A"):
    """Brinjal / eggplant, calyx up: the dark pupil of the eye."""
    pts = []
    for i in range(48):
        t = 2 * math.pi * i / 48
        y = -math.cos(t)
        # narrow neck at the top, round bottom
        hw = 46 * math.sin(t) * (0.55 + 0.45 * (y + 1) / 2) ** 1.1
        pts.append((hw, 8 + 62 * y if y > 0 else 8 + 66 * y))
    s = f'<g transform="scale({scale:.3f})">'
    s += (f'<defs><radialGradient id="egp" cx="0.38" cy="0.55" r="0.75"><stop offset="0" stop-color="{body[0]}"/>'
          f'<stop offset="1" stop-color="{body[1]}"/></radialGradient></defs>')
    s += f'<path d="{smooth(pts)}" fill="url(#egp)"/>'
    s += '<ellipse cx="-17" cy="22" rx="9" ry="22" fill="#FFFFFF" opacity="0.22" transform="rotate(12 -17 22)"/>'
    # calyx: five sepals over the neck + stem
    for k, a in enumerate([-70, -35, 0, 35, 70]):
        r = math.radians(a)
        tip = (math.sin(r) * 34, -46 + (1 - math.cos(r)) * 30 + 6)
        s += blade((0, -58), tip, 15, 5 if a >= 0 else -5, calyx if k % 2 else calyx_dark)
    s += '<path d="M0,-56 C-2,-70 4,-80 10,-88" stroke="#4C7A2A" stroke-width="9" stroke-linecap="round" fill="none"/>'
    return s + "</g>"


def grapes(scale=1.0, rnd=None):
    """Bunch of grapes, stem up: the dark pupil of the eye."""
    rnd = rnd or random.Random(4)
    r = 11.5
    rows = [4, 4, 3, 3, 2, 1]          # berries per row, top to bottom
    s = f'<g transform="scale({scale:.3f})">'
    s += ('<defs><radialGradient id="grape" cx="0.35" cy="0.32" r="0.75"><stop offset="0" stop-color="#7A66C8"/>'
          '<stop offset="0.55" stop-color="#4A3898"/><stop offset="1" stop-color="#22175C"/></radialGradient></defs>')
    # stem, a small vine leaf and a tendril
    s += '<path d="M2,-50 C3,-62 9,-72 16,-80" stroke="#6B4A2A" stroke-width="6" stroke-linecap="round" fill="none"/>'
    s += blade((6, -58), (40, -70), 22, -8, "#4E9A2E", vein="#BFE08A")
    s += '<path d="M8,-62 c-10,-4 -18,2 -16,9 c2,6 10,5 10,-1" stroke="#6FAE3A" stroke-width="3" fill="none" stroke-linecap="round"/>'
    berries = []
    y = -42
    for n in rows:
        for i in range(n):
            x = (i - (n - 1) / 2) * (2 * r * 0.95) + rnd.uniform(-1.5, 1.5)
            berries.append((x, y + rnd.uniform(-1.5, 1.5)))
        y += r * 1.62
    # draw back to front (top rows first so lower berries overlap them)
    for (x, yy) in berries:
        s += f'<circle cx="{f(x)}" cy="{f(yy)}" r="{f(r)}" fill="url(#grape)" stroke="#160F3D" stroke-width="1.6"/>'
        s += f'<ellipse cx="{f(x - r * 0.35)}" cy="{f(yy - r * 0.38)}" rx="{f(r * 0.28)}" ry="{f(r * 0.18)}" fill="#FFFFFF" opacity="0.55" transform="rotate(-30 {f(x - r * 0.35)} {f(yy - r * 0.38)})"/>'
    return s + "</g>"


# ---------------------------------------------------------------- crop heads for the vane (local: base at 0, along +x)
def wheat_ear(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.2)},0" stroke="#C9A54A" stroke-width="{f(L * 0.035)}"/>'
    n = 7
    for i in range(n):
        x = L * (0.22 + 0.68 * i / (n - 1))
        sz = L * (0.17 - 0.05 * i / n)
        for side in (-1, 1):
            ang = side * 28
            gx, gy = x + L * 0.02, side * L * 0.045
            s += g(gx, gy, ang, wheat_grain(sz, sz * 0.55, "#E2B23E", "#A9761C", "#F7DC8A"))
            # awn
            a = math.radians(ang)
            ax, ay = gx + math.cos(a) * sz * 0.5, gy + math.sin(a) * sz * 0.5
            s += f'<path d="M{f(ax)},{f(ay)} L{f(ax + L * 0.34)},{f(ay + side * L * 0.06)}" stroke="#E9CB72" stroke-width="{f(L * 0.012)}" opacity="0.9"/>'
    return s


def rice_panicle(L, rnd):
    s = f'<path d="M0,0 Q{f(L * 0.5)},{f(-L * 0.08)} {f(L)},{f(L * 0.16)}" stroke="#B9A35C" stroke-width="{f(L * 0.03)}" fill="none"/>'
    for i in range(9):
        u = 0.25 + 0.72 * i / 8
        x = L * u
        y = -L * 0.08 * 2 * u * (1 - u) * 2 + L * 0.16 * u * u
        side = -1 if i % 2 else 1
        s += g(x + 3, y + side * L * 0.06, 20 + side * 25, wheat_grain(L * 0.15, L * 0.06, "#EADCA6", "#B79A4E", "#FFF6D8"))
    return s


def millet_spike(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.25)},0" stroke="#8E9A4A" stroke-width="{f(L * 0.04)}"/>'
    s += f'<rect x="{f(L * 0.22)}" y="{f(-L * 0.09)}" width="{f(L * 0.78)}" height="{f(L * 0.18)}" rx="{f(L * 0.09)}" fill="#8F8A52"/>'
    for i in range(14):
        for j in range(3):
            x = L * (0.27 + 0.69 * i / 13)
            y = (-0.055 + 0.055 * j) * L + (0.02 * L if i % 2 else 0) - 0.01 * L
            s += f'<circle cx="{f(x)}" cy="{f(y)}" r="{f(L * 0.024)}" fill="#C8BD7A"/>'
    return s


def sorghum_head(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.4)},0" stroke="#9AA556" stroke-width="{f(L * 0.04)}"/>'
    for i in range(26):
        a = rnd.uniform(0, 2 * math.pi)
        rr = rnd.uniform(0, 1) ** 0.6
        x = L * (0.68 + 0.28 * rr * math.cos(a))
        y = L * 0.16 * rr * math.sin(a)
        col = rnd.choice(["#B5482A", "#C9622E", "#9E3B22", "#D47A3A"])
        s += g(x, y, 0, round_seed(L * 0.055, col, "#5E2412"))
    return s


def maize_cob(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.2)},0" stroke="#7FA83E" stroke-width="{f(L * 0.05)}"/>'
    for i in range(10):
        for j in range(-2, 3):
            x = L * (0.28 + 0.66 * i / 9)
            taper = 1 - 0.35 * (i / 9) ** 2
            y = j * L * 0.05 * taper
            s += g(x, y, 0, kernel(L * 0.062, L * 0.05 * taper, "#F2C230", "#B5841A"))
    s += blade((L * 0.15, 0), (L * 0.62, -L * 0.16), L * 0.13, -L * 0.04, "#6FA83A")
    s += blade((L * 0.15, 0), (L * 0.58, L * 0.17), L * 0.13, L * 0.04, "#4F8F2E")
    return s


def soy_pods(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.45)},0" stroke="#7E9A3E" stroke-width="{f(L * 0.035)}"/>'
    for k, (a, l) in enumerate([(-28, 0.55), (4, 0.6), (32, 0.5)]):
        r = math.radians(a)
        bx, by = L * 0.42, 0
        tx, ty = bx + math.cos(r) * L * l, by + math.sin(r) * L * l
        s += blade((bx, by), (tx, ty), L * 0.16, L * 0.03, "#93B84A" if k != 1 else "#7FA83E")
        for b in (0.3, 0.55, 0.78):
            s += f'<circle cx="{f(bx + (tx - bx) * b)}" cy="{f(by + (ty - by) * b)}" r="{f(L * 0.045)}" fill="#B3CF6A" opacity="0.8"/>'
    return s


def cotton_boll(L, rnd):
    s = f'<path d="M0,0 L{f(L * 0.5)},0" stroke="#7A5A3A" stroke-width="{f(L * 0.04)}"/>'
    for a in (-60, -20, 20, 60):
        r = math.radians(a)
        s += blade((L * 0.5, 0), (L * 0.5 + math.cos(r) * L * 0.3, math.sin(r) * L * 0.3), L * 0.1, 0, "#7A5A3A")
    for (x, y, rr) in [(0.72, -0.1, 0.15), (0.72, 0.1, 0.15), (0.86, 0, 0.16), (0.62, 0, 0.13)]:
        s += f'<circle cx="{f(L * x)}" cy="{f(L * y)}" r="{f(L * rr)}" fill="#FBFAF4" stroke="#D9D3C2" stroke-width="{f(L * 0.012)}"/>'
    return s


# ---------------------------------------------------------------- eye made of seeds (shared)
def seed_eye(pupil_scale=1.0, band_fill=True, rnd=None):
    rnd = rnd or random.Random(7)
    s = ""
    (r0, r1, r2, r3, r4) = RINGS
    bands = [
        (r0, "#C9952C"),   # wheat (gold fringe)
        (r1, "#3E8E34"),   # peas (green)
        (r2, "#9C4524"),   # sorghum (bronze)
        (r3, "#1C8F8C"),   # mung beans (teal)
        (r4, "#1A1546"),   # pupil
    ]
    if band_fill:
        for (rx, ry, dy), col in bands:
            s += f'<path d="{smooth(egg(rx, ry, dy))}" fill="{col}"/>'
    # wheat grains, radial, two staggered rows
    for row, (fr, ph) in enumerate([(0.93, 0.0), (0.86, 0.5)]):
        rx, ry, dy = r0
        mx, my, mdy = rx * fr, ry * fr, dy
        for (x, y, a) in ring_positions(mx, my, mdy, 15.0, phase=ph):
            s += g(x, y, a + 90, wheat_grain(30, 15))
    # peas
    rx = (r1[0] + r2[0]) / 2 + 1
    ry = (r1[1] + r2[1]) / 2 + 1
    for (x, y, a) in ring_positions(rx, ry, (r1[2] + r2[2]) / 2, 21.5):
        s += g(x, y, 0, round_seed(11.5, rnd.choice(["#5DB548", "#4FA83E", "#6CC04F"]), "#24601E", hilum="#2E6B26"))
    # sorghum
    rx = (r2[0] + r3[0]) / 2
    ry = (r2[1] + r3[1]) / 2
    for (x, y, a) in ring_positions(rx, ry, (r2[2] + r3[2]) / 2, 20.0):
        s += g(x, y, 0, round_seed(10.5, rnd.choice(["#C2562A", "#B04A24", "#D06A34"]), "#5E2412"))
    # mung beans, tangential
    rx = (r3[0] + r4[0]) / 2
    ry = (r3[1] + r4[1]) / 2
    for (x, y, a) in ring_positions(rx, ry, (r3[2] + r4[2]) / 2, 19.0):
        s += g(x, y, a, bean(10.5, 8.0, rnd.choice(["#23A69E", "#1E9C95", "#2BB3A8"]), "#0C5753"))
    # pupil: a bunch of grapes
    s += g(0, r4[2] + 6, 0, grapes(pupil_scale, rnd))
    return s


def rachis(y0, y1, w0, w1, fill, ticks=None, tick_side=1):
    """Shaft from y0 (top) to y1 (bottom), tapering w0 -> w1; optional ruler ticks below the vane."""
    n = 40
    left, right = [], []
    for i in range(n + 1):
        y = y0 + (y1 - y0) * i / n
        w = w0 + (w1 - w0) * i / n
        x = rachis_x(y)
        left.append((x - w / 2, y))
        right.append((x + w / 2, y))
    s = f'<path d="{poly(left + list(reversed(right)))}" fill="{fill}"/>'
    if ticks:
        ystart, yend, step, col = ticks
        k = 0
        y = ystart
        while y < yend:
            w = w0 + (w1 - w0) * (y - y0) / (y1 - y0)
            x = rachis_x(y)
            long = k % 5 == 0
            ln = (24 if long else 13)
            xs = x + tick_side * w / 2
            s += f'<path d="M{f(xs)},{f(y)} L{f(xs + tick_side * ln)},{f(y - ln * 0.08)}" stroke="{col}" stroke-width="{3.2 if long else 2.4}" stroke-linecap="round"/>'
            y += step
            k += 1
    return s


def place(body, ex=538, ey=478, rot=32, sc=0.74):
    return f'<g transform="translate({ex},{ey}) rotate({rot}) scale({sc})">{body}</g>'


def svg(defs, bg, body):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{W}" viewBox="0 0 {W} {W}">'
            f'<defs>{defs}</defs>{bg}{body}</svg>')


# ---------------------------------------------------------------- concept A: Crop Ocellus (leaf-blade vane, seed eye, dark)
def concept_a():
    rnd = random.Random(11)
    defs = ('<radialGradient id="bgA" cx="0.42" cy="0.36" r="0.8"><stop offset="0" stop-color="#145A5E"/>'
            '<stop offset="0.6" stop-color="#0B3640"/><stop offset="1" stop-color="#061B22"/></radialGradient>')
    bg = f'<rect width="{W}" height="{W}" fill="url(#bgA)"/>'
    b = ""
    # loose barbs below the vane: rice / wheat leaf blades
    y = 400
    k = 0
    while y < 760:
        for side in (-1, 1):
            L = 175 - (y - 400) * 0.26
            ang = math.radians(52 + rnd.uniform(-5, 5))
            x0 = rachis_x(y)
            tip = (x0 + side * math.sin(ang) * L, y - math.cos(ang) * L)
            col = rnd.choice(["#3E8A3A", "#5E9F38", "#8AAE3C", "#B49A3A"])
            b += blade((x0, y), tip, 13, side * 10, col, 0.95, vein="#D7E6A2")
        y += 34 + k * 2
        k += 1
    b += rachis(-200, 900, 7, 18, "#D8BE6A", ticks=(450, 880, 17, "#F2E6BE"), tick_side=1)
    # vane: many leaf blades from the rachis to the outline
    out = vane_outline(140)
    blades = []
    for (x, y) in out:
        if abs(x) < 4:
            continue
        drop = 0.62 * abs(x) + 18
        y0 = min(VBOT - 5, y + drop)
        base = (rachis_x(y0), y0)
        over = 1.06
        tip = (base[0] + (x - base[0]) * over, base[1] + (y - base[1]) * over)
        d_eye = math.hypot(x / 1.2, y + 10)
        palette = ["#2F7D32", "#3F8F2F", "#5DA436", "#7DB23A"] if d_eye < 190 else ["#5DA436", "#8DB33A", "#B6A33A", "#D4A83A"]
        blades.append((y, blade(base, tip, 17, (8 if x > 0 else -8), rnd.choice(palette), 0.96, vein="#E3EDB0")))
    for _, s in sorted(blades, key=lambda t: -t[0]):
        b += s
    # soft glow behind the eye
    b += f'<path d="{smooth(egg(170, 208, 0))}" fill="#0B2E2A" opacity="0.35"/>'
    b += seed_eye(rnd=rnd)
    return svg(defs, bg, place(b))


# ---------------------------------------------------------------- concept B: Harvest Fan (crop heads form the vane, light)
def concept_b(layer="full"):
    """layer: full (icon), fg (feather on transparent), bg (background only), mono (white silhouette, eye rings cut out)."""
    rnd = random.Random(5)
    defs = ('<radialGradient id="bgB" cx="0.45" cy="0.4" r="0.75"><stop offset="0" stop-color="#FFFBF0"/>'
            '<stop offset="1" stop-color="#EFE3C6"/></radialGradient>')
    bg = f'<rect width="{W}" height="{W}" fill="url(#bgB)"/>'
    b = ""
    # tail: leaf blades from the rachis (lower vane) and loose barbs
    y = 190
    while y < 760:
        for side in (-1, 1):
            u = (y - 190) / 570
            L = 200 * (1 - u) ** 0.7 + 50
            x0 = rachis_x(y)
            ang = math.radians(50 + 10 * u)
            tip = (x0 + side * math.sin(ang) * L, y - math.cos(ang) * L)
            col = rnd.choice(["#5E9F38", "#7DB23A", "#4E8F2E", "#8DB33A"])
            b += blade((x0, y), tip, 17 - 6 * u, side * 10, col, 1, vein="#E7F0C0")
        y += 30
    b += rachis(-200, 900, 8, 19, "#B48A3C", ticks=(470, 880, 17, "#6B4E1E"), tick_side=1)
    # crop heads around the eye, symmetric, wheat at the tip
    order = [wheat_ear, rice_panicle, millet_spike, sorghum_head, maize_cob, soy_pods, cotton_boll]
    items = []
    seq = [wheat_ear, wheat_ear, rice_panicle, rice_panicle, millet_spike, sorghum_head, sorghum_head,
           maize_cob, soy_pods, soy_pods, cotton_boll]
    for side in (-1, 1):
        for i, kind in enumerate(seq):
            a = -90 + side * (9 + i * 13.5)           # degrees from the eye centre; -90 = up
            r = math.radians(a)
            # start inside the eye edge so the stems tuck under it
            ex, ey = 110 * math.cos(r), -6 + 138 * math.sin(r)
            L = 150 - i * 3
            body = kind(L, rnd)
            flip = -1 if side < 0 else 1
            items.append((i, g(ex, ey, a, f'<g transform="scale(1,{flip})">{body}</g>')))
    items.append((-1, g(0, -128, -90, wheat_ear(150, rnd))))
    for _, sv in sorted(items, key=lambda t: -t[0]):
        b += sv
    b += f'<path d="{smooth(egg(160, 197, 0))}" fill="#FFF8E8"/>'
    b += seed_eye(rnd=rnd)
    if layer == "fg":
        return svg(defs, "", place(b, sc=0.72))
    if layer == "bg":
        return svg(defs, bg, "")
    if layer == "mono":
        cuts = "".join(
            f'<path d="{smooth(egg(rx, ry, dy))}" fill="none" stroke="black" stroke-width="{w}"/>'
            for (rx, ry, dy, w) in [(157, 193, 0, 9), (RINGS[1][0], RINGS[1][1], RINGS[1][2], 8),
                                    (RINGS[3][0], RINGS[3][1], RINGS[3][2], 8), (RINGS[4][0], RINGS[4][1], RINGS[4][2], 7)])
        mdefs = defs + ('<filter id="white"><feColorMatrix type="matrix" values="0 0 0 0 1  0 0 0 0 1  0 0 0 0 1  0 0 0 1 0"/></filter>'
                        f'<mask id="cut" maskUnits="userSpaceOnUse" x="0" y="0" width="{W}" height="{W}">'
                        f'<rect width="{W}" height="{W}" fill="white"/>{place(cuts, sc=0.72)}</mask>')
        return svg(mdefs, "", f'<g mask="url(#cut)"><g filter="url(#white)">{place(b, sc=0.72)}</g></g>')
    return svg(defs, bg, place(b, sc=0.72))


# ---------------------------------------------------------------- concept C: Leaf & Grain (minimal nested shapes)
def concept_c():
    defs = ('<linearGradient id="bgC" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#0E6B5A"/>'
            '<stop offset="1" stop-color="#0B3F4F"/></linearGradient>'
            '<linearGradient id="leafC" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#9BD04F"/>'
            '<stop offset="1" stop-color="#2E8B3A"/></linearGradient>'
            '<linearGradient id="goldC" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#F6CF5C"/>'
            '<stop offset="1" stop-color="#D99A2B"/></linearGradient>')
    bg = f'<rect width="{W}" height="{W}" fill="url(#bgC)"/>'
    b = ""
    # a few sweeping leaves below
    for i, y in enumerate([450, 515, 580, 645]):
        for side in (-1, 1):
            L = 150 - i * 22
            x0 = rachis_x(y)
            b += blade((x0, y), (x0 + side * L * 0.82, y - L * 0.6), 20 - i * 2, side * 12, "#7CC04A" if side > 0 else "#5AAE42", 1)
    b += rachis(-200, 900, 9, 19, "#F3E7C2", ticks=(460, 880, 17, "#F3E7C2"), tick_side=1)
    # vane = one big leaf with veins (= barbs)
    b += f'<path d="{smooth(vane_outline(60))}" fill="url(#leafC)"/>'
    for (x, y) in vane_outline(46):
        if abs(x) < 10:
            continue
        y0 = min(VBOT - 15, y + 0.6 * abs(x) + 15)
        b += f'<path d="M{f(rachis_x(y0))},{f(y0)} Q{f(x * 0.5)},{f((y + y0) / 2 + 6)} {f(x * 0.93)},{f(y + (y0 - y) * 0.07)}" stroke="#D6F0A8" stroke-width="3" fill="none" opacity="0.55"/>'
    gap = "#0E5A4C"
    # nested crop shapes: wheat grain (gold) > sorghum seed (bronze) > mung bean (teal) > eggplant (indigo)
    def grain_shape(rx, ry, dy):
        pts = []
        for i in range(60):
            t = 2 * math.pi * i / 60
            pts.append((rx * math.sin(t) * (1 - 0.12 * math.cos(t)) ** 1.0, dy - ry * math.cos(t) * (1 + 0.06 * math.sin(t) ** 2)))
        return smooth(pts)
    b += f'<path d="{grain_shape(150, 190, -6)}" fill="url(#goldC)" stroke="{gap}" stroke-width="9"/>'
    b += '<path d="M0,-170 Q14,-60 0,170" stroke="#B57A1E" stroke-width="7" fill="none" opacity="0.55"/>'
    b += f'<path d="{smooth(egg(112, 140, -16, 0.08))}" fill="#B7502A" stroke="{gap}" stroke-width="8"/>'
    b += f'<path d="{smooth(egg(84, 106, -22, 0.06))}" fill="#20A39A" stroke="{gap}" stroke-width="8"/>'
    b += '<ellipse cx="-30" cy="-70" rx="22" ry="10" fill="#FFFFFF" opacity="0.25" transform="rotate(-30 -30 -70)"/>'
    b += g(0, -22, 0, eggplant(1.0, body=("#4B3A9A", "#191245")))
    return svg(defs, bg, place(b))


# ---------------------------------------------------------------- concept D: Seed Mosaic (everything made of kernels)
def concept_d():
    rnd = random.Random(3)
    defs = ('<radialGradient id="bgD" cx="0.45" cy="0.4" r="0.8"><stop offset="0" stop-color="#22302F"/>'
            '<stop offset="1" stop-color="#0E1515"/></radialGradient>')
    bg = f'<rect width="{W}" height="{W}" fill="url(#bgD)"/>'
    b = rachis(-200, 900, 7, 16, "#CDB06A")
    # loose barbs: rows of rice grains
    y = 420
    while y < 760:
        for side in (-1, 1):
            L = 160 - (y - 420) * 0.28
            x0 = rachis_x(y)
            a = math.radians(-35 if side > 0 else -145)
            n = int(L / 13)
            for i in range(1, n + 1):
                px, py = x0 + math.cos(a) * 13 * i, y + math.sin(a) * 13 * i - (i * i) * 0.25
                b += g(px, py, math.degrees(a), wheat_grain(14, 6.5, rnd.choice(["#D9C27A", "#C8B060", "#E6D59A"]), "#8E7A3A", "#FFF3C8"))
        y += 32
    # vane + eye as a mosaic: seeds along barb lines, coloured by ring
    out = vane_outline(70)
    seeds = []
    for (x, y) in out:
        if abs(x) < 8:
            continue
        y0 = min(VBOT - 5, y + 0.6 * abs(x) + 18)
        x0 = rachis_x(y0)
        L = math.dist((x0, y0), (x, y))
        n = int(L / 12)
        ang = math.degrees(math.atan2(y - y0, x - x0))
        for i in range(1, n + 1):
            t = i / n
            px, py = x0 + (x - x0) * t, y0 + (y - y0) * t
            seeds.append((px, py, ang))
    def ring_of(px, py):
        for idx, (rx, ry, dy) in enumerate(reversed(RINGS)):
            if (px / rx) ** 2 + ((py - dy) / ry) ** 2 <= 1:
                return 4 - idx
        return -1
    body = ""
    for (px, py, ang) in seeds:
        r = ring_of(px, py)
        if r >= 0:
            continue
        col = rnd.choice(["#5DA436", "#7DB23A", "#3F8F2F"]) if math.hypot(px, py) < 230 else rnd.choice(["#B6A33A", "#D4A83A", "#8DB33A"])
        body += g(px, py, ang, wheat_grain(15, 7.5, col, "#2F5A1E", "#E8F2B0"))
    b += body
    # eye: rings of seeds, denser
    b += f'<path d="{smooth(egg(158, 194, 0))}" fill="#0E1515" opacity="0.6"/>'
    ring_kinds = [
        ("wheat", "#E4B64A"), ("pea", "#5DB548"), ("sorghum", "#C2562A"), ("mung", "#23A69E"), ("bluecorn", "#2B2C7A"),
    ]
    for idx, (rx, ry, dy) in enumerate(RINGS):
        nxt = RINGS[idx + 1] if idx + 1 < len(RINGS) else (0, 0, dy)
        kind, col = ring_kinds[idx]
        rows = 2 if idx < 4 else 4
        for row in range(rows):
            fr = (row + 0.5) / rows
            mrx = rx - (rx - nxt[0]) * fr
            mry = ry - (ry - nxt[1]) * fr
            mdy = dy + (nxt[2] - dy) * fr
            if mrx < 8:
                continue
            for (x, y, a) in ring_positions(mrx, mry, mdy, 12.5 if idx < 4 else 11.5, phase=row * 0.5):
                if kind == "wheat":
                    b += g(x, y, a + 90, wheat_grain(17, 8.5))
                elif kind == "pea":
                    b += g(x, y, 0, round_seed(6.6, rnd.choice(["#5DB548", "#4FA83E", "#6CC04F"]), "#24601E"))
                elif kind == "sorghum":
                    b += g(x, y, 0, round_seed(6.2, rnd.choice(["#C2562A", "#B04A24", "#D06A34"]), "#5E2412"))
                elif kind == "mung":
                    b += g(x, y, a, bean(6.6, 5.0, rnd.choice(["#23A69E", "#1E9C95", "#2BB3A8"]), "#0C5753"))
                else:
                    b += g(x, y, a + 90, kernel(10, 9, rnd.choice(["#2B2C7A", "#3A2E8C", "#24206A", "#4A3A9C"]), "#120F3A"))
    b += g(0, RINGS[4][2], 0, kernel(16, 14, "#3A2E8C", "#120F3A"))
    return svg(defs, bg, place(b))


CONCEPTS = {
    "A": ("Crop Ocellus", "Leaf-blade vane; the eye is rings of wheat, peas, sorghum and mung beans around an eggplant", concept_a),
    "B": ("Harvest Fan", "Wheat, rice, millet, sorghum, maize, soybean and cotton heads ring the eye; leaf-blade tail", concept_b),
    "C": ("Leaf & Grain", "Minimal: one leaf vane; nested wheat grain, sorghum seed, mung bean and eggplant", concept_c),
    "D": ("Seed Mosaic", "The whole feather built from grains and kernels, ring by ring", concept_d),
}

if __name__ == "__main__":
    import sys
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    for key, (name, desc, fn) in CONCEPTS.items():
        open(f"{out}/concept_{key}.svg", "w").write(fn())
        print(key, name)
