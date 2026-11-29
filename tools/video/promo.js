'use strict';
// ================================================================================================
// Video 1: 30 s promo. One continuous scene, sections cross-fade.
// ================================================================================================

let PR = null; // precomputed per-splat randoms
function prep() {
  if (PR) return PR;
  const n = D.crop.n, r = rng(7);
  const dir = new Float32Array(3 * n), delay = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    let x, y, z, l;
    do { x = r() * 2 - 1; y = r() * 2 - 1; z = r() * 2 - 1; l = x * x + y * y + z * z; } while (l > 1 || l < 0.01);
    l = Math.sqrt(l); dir[3 * i] = x / l; dir[3 * i + 1] = y / l; dir[3 * i + 2] = z / l;
    const yy = D.crop.d[13 * i + 1];
    delay[i] = 0.55 * r() + clamp((yy + 0.1) / 0.25) * 0.6; // lower parts first: the plant "grows"
  }
  const fn = D.full.n, fr = rng(11), jit = new Float32Array(3 * fn);
  for (let i = 0; i < 3 * fn; i++) jit[i] = fr() * 2 - 1;
  PR = { dir, delay, jit };
  return PR;
}
const hex = h => [parseInt(h.slice(1, 3), 16) / 255, parseInt(h.slice(3, 5), 16) / 255, parseInt(h.slice(5, 7), 16) / 255];
const T = () => D.info.traits.segments;
const fmt = (v, d = 1) => v.toLocaleString('en-US', { minimumFractionDigits: d, maximumFractionDigits: d });

// section header on the left: step number + title + body
function sectionText(t, a, b, num, title, body, o = {}) {
  const k = env(t, a, b, 0.6, 0.45);
  if (k <= 0) return;
  ctx.save(); ctx.globalAlpha = k;
  const x = o.x ?? 120, y = o.y ?? 360;
  if (num) {
    const kk = E.outExpo(prog(t, a, a + 0.8));
    ctx.fillStyle = COL.green; ctx.fillRect(x, y - 52, 60 * kk, 4);
    text(num, x + 76, y - 40, { size: 26, weight: 700, color: COL.green, letter: 4, alpha: kk });
  }
  rise(title, x, y + 40, t, a + 0.1, { size: o.titleSize || 72, weight: 800, display: true, per: 0.07 });
  if (body) para(body, x, y + 120, o.bodyW || 640, { size: 32, weight: 400, color: COL.dim, t, t0: a + 0.35, lh: 46 });
  ctx.restore();
}

// step rail at the top: 5 steps, the current one highlighted
const STEPS = ['Capture', 'Reconstruct', 'Scale', 'Segment', 'Measure'];
function stepRail(t, active, alpha) {
  if (alpha <= 0) return;
  ctx.save(); ctx.globalAlpha = alpha;
  const x0 = 120, y = 92, gap = 300;
  STEPS.forEach((s, i) => {
    const x = x0 + i * gap, on = i === active, done = i < active;
    ctx.beginPath(); ctx.arc(x, y, on ? 11 : 8, 0, Math.PI * 2);
    ctx.fillStyle = on ? COL.green : done ? 'rgba(123,228,149,0.55)' : 'rgba(255,255,255,0.22)'; ctx.fill();
    if (i < STEPS.length - 1) { ctx.fillStyle = done ? 'rgba(123,228,149,0.45)' : 'rgba(255,255,255,0.12)'; ctx.fillRect(x + 18, y - 1.5, gap - 36, 3); }
    text(s, x + 22, y + 9, { size: 24, weight: on ? 700 : 500, color: on ? COL.text : COL.faint });
  });
  ctx.restore();
}

function counter(label, value, unit, x, y, k, color = COL.text, dec = 1) {
  const v = value * E.outExpo(k);
  text(label, x, y, { size: 24, weight: 600, color: COL.faint, letter: 1.5 });
  text(fmt(v, dec), x, y + 58, { size: 56, weight: 800, display: true, color });
  const w = measure(fmt(value, dec), { size: 56, weight: 800, display: true });
  text(unit, x + w + 12, y + 58, { size: 28, weight: 600, color: COL.dim });
}

scene('promo', 30, t => {
  const P = prep();
  background(t);
  const plantOnly = new Set([1, 2]);

  // ---------------------------------------------------------------- 0-4.4  intro: the plant assembles from splats
  if (t < 4.6) {
    const a = 1 - E.inOut(prog(t, 3.9, 4.6));
    const cam = new Cam(D.plantCenter, 20 + t * 14, 16, 0.52, 36, 500, 30);
    drawSplats(D.crop, cam, {
      mod: (i, s) => {
        if (!plantOnly.has(D.labels[i])) return false;
        const k = E.outExpo(prog(t, 0.2 + P.delay[i], 1.6 + P.delay[i]));
        const R = 0.35 * (1 - k);
        s[0] += P.dir[3 * i] * R; s[1] += P.dir[3 * i + 1] * R; s[2] += P.dir[3 * i + 2] * R;
        s[12] *= k;
        const g = 0.18 + 0.82 * k; for (let j = 3; j < 9; j++) s[j] *= g * g;
        // a green glint while flying
        s[9] = lerp(0.55, s[9], k); s[10] = lerp(1.0, s[10], k); s[11] = lerp(0.7, s[11], k);
      },
    });
    blitGL(a, cam);
    // title block
    ctx.save(); ctx.globalAlpha = a;
    const tk = E.outExpo(prog(t, 0.9, 1.9));
    if (D.logo && tk > 0) {
      const ls = 150 * (0.85 + 0.15 * tk);
      ctx.save(); ctx.globalAlpha *= tk; ctx.drawImage(D.logo, 120, 335 - ls - 26, ls, ls); ctx.restore();
    }
    text('ON-DEVICE 3D PHENOTYPING', 120, 400, { size: 26, weight: 700, color: COL.green, letter: 6, alpha: tk });
    rise('SasyaMetric', 112, 530, t, 1.1, { size: 150, weight: 800, display: true, per: 0.1, dur: 0.9 });
    para('Turn a 2-minute phone video of a plant into a measurable 3D model: height, volume, surface area and leaf area, without leaving the phone.',
      120, 620, 760, { size: 34, color: COL.dim, t, t0: 1.9, lh: 50 });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 4.2-9.3  capture: the real camera path
  if (t > 4.1 && t < 9.4) {
    const k = env(t, 4.2, 9.3, 0.6, 0.5);
    stepRail(t, 0, k);
    sectionText(t, 4.2, 9.3, '01', 'Capture', 'Walk around the plant for up to 2 minutes. ARCore tracks the phone, so every photo comes with its exact position.');
    const cam = new Cam([0, 0.12, 0], 35 + (t - 4.2) * 9, 30, 3.1, 36, 440, 150);
    drawSplats(D.crop, cam, { mod: (i, s) => { s[12] *= 0.9; } });
    blitGL(k * 0.95, cam);
    const n = D.cams.length / 12, shown = Math.floor(n * E.inOut(prog(t, 4.5, 8.4)));
    ctx.save(); ctx.globalAlpha = k;
    const v = cam.view();
    for (let i = 0; i < shown; i += 2) {
      const c = D.cams.subarray(12 * i, 12 * i + 12);
      const p = [c[0], c[1], c[2]], r = [c[3], c[4], c[5]], u = [c[6], c[7], c[8]], f = [c[9], c[10], c[11]];
      const d = 0.07, hw = 0.05, hh = 0.028;
      const corner = (sx, sy) => [p[0] + f[0] * d + r[0] * hw * sx + u[0] * hh * sy, p[1] + f[1] * d + r[1] * hw * sx + u[1] * hh * sy, p[2] + f[2] * d + r[2] * hw * sx + u[2] * hh * sy];
      const q = [corner(-1, -1), corner(1, -1), corner(1, 1), corner(-1, 1)];
      const age = (shown - i) / n, col = i > shown - 6 ? COL.amber : `rgba(123,228,149,${0.35 + 0.5 * (1 - age)})`;
      const w = i > shown - 6 ? 2.6 : 1.4;
      for (let j = 0; j < 4; j++) { line3(cam, p, q[j], col, w); line3(cam, q[j], q[(j + 1) % 4], col, w); }
    }
    // path line
    ctx.beginPath(); let first = true;
    for (let i = 0; i < shown; i++) {
      const pp = cam.project([D.cams[12 * i], D.cams[12 * i + 1], D.cams[12 * i + 2]]);
      if (!pp) continue; if (first) { ctx.moveTo(pp[0], pp[1]); first = false; } else ctx.lineTo(pp[0], pp[1]);
    }
    ctx.strokeStyle = 'rgba(123,228,149,0.5)'; ctx.lineWidth = 2; ctx.stroke();
    // live photo at the head of the path
    if (shown > 0) {
      const i = shown - 1, ph = D.photos[Math.min(299, Math.round(i / 20) * 20)] || D.photos[0];
      const hp = cam.project([D.cams[12 * i], D.cams[12 * i + 1], D.cams[12 * i + 2]]);
      if (hp && ph) {
        const w = 300, h = 169, x = Math.min(W - w - 40, hp[0] + 30), y = Math.max(140, hp[1] - h - 30);
        ctx.save(); ctx.shadowColor = 'rgba(0,0,0,0.6)'; ctx.shadowBlur = 30;
        rrect(x, y, w, h, 14); ctx.clip(); ctx.drawImage(ph, x, y, w, h); ctx.restore();
        rrect(x, y, w, h, 14); ctx.strokeStyle = COL.amber; ctx.lineWidth = 3; ctx.stroke();
      }
    }
    // counters
    const nk = prog(t, 4.5, 8.4);
    text(`${Math.round(300 * E.inOut(nk))} photos · 115 s · tracked by ARCore`, 120, 640, { size: 28, weight: 600, color: COL.amber });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 9.1-13.8  reconstruct: Gaussian splatting trains
  if (t > 9.0 && t < 13.9) {
    const k = env(t, 9.1, 13.8, 0.6, 0.5);
    stepRail(t, 1, k);
    sectionText(t, 9.1, 13.8, '02', 'Reconstruct in 3D', 'Gaussian Splatting trains on the phone\'s own GPU. No cloud, no PC.', { bodyW: 640 });
    const tr = E.inOut(prog(t, 9.3, 12.9));
    const cam = new Cam([0, 0.0, 0], 60 + (t - 9.1) * 10, 26, 1.15, 40, 400, 10);
    const P2 = prep();
    drawSplats(D.full, cam, {
      clip: [900, 160, 900, 780],
      mod: (i, s) => {
        if (s[0] * s[0] + s[1] * s[1] + s[2] * s[2] > 1.44) return false; // far room: hidden behind the table anyway
        // early training: few, blurry Gaussians (it starts from ~5,000 tracked points and densifies)
        if ((P2.jit[3 * i] + 1) / 2 > Math.max(0.04, Math.pow(tr, 0.8))) return false;
        const a = Math.pow(0.012 * (1 - tr), 2); s[3] += a; s[6] += a; s[8] += a;
        const jj = 0.03 * (1 - tr);
        s[0] += P2.jit[3 * i] * jj; s[1] += P2.jit[3 * i + 1] * jj; s[2] += P2.jit[3 * i + 2] * jj;
        s[12] *= 0.35 + 0.65 * tr;
      },
    });
    glWindow(900, 160, 900, 780, cam, k, 'Training · on-device');
    ctx.save(); ctx.globalAlpha = k;
    // progress ring
    const cx = 190, cy = 700, R = 66;
    ctx.lineWidth = 10; ctx.strokeStyle = 'rgba(255,255,255,0.12)'; ctx.beginPath(); ctx.arc(cx, cy, R, 0, Math.PI * 2); ctx.stroke();
    ctx.strokeStyle = COL.green; ctx.lineCap = 'round'; ctx.beginPath(); ctx.arc(cx, cy, R, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * tr); ctx.stroke();
    text(`${Math.round(100 * tr)}%`, cx, cy + 14, { size: 40, weight: 800, display: true, align: 'center' });
    text('GAUSSIANS', 300, 680, { size: 22, weight: 700, color: COL.faint, letter: 2 });
    text(Math.round(D.info.train.splats * tr).toLocaleString('en-US'), 300, 736, { size: 56, weight: 800, display: true });
    text(`${D.info.train.steps.toLocaleString('en-US')} steps · ≈ ${Math.round(D.info.train.train_seconds / 60)} min on a Pixel 9`, 120, 840, { size: 28, weight: 600, color: COL.amber });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 13.6-17.6  scale: two points on the ruler
  if (t > 13.5 && t < 17.7) {
    const k = env(t, 13.6, 17.6, 0.6, 0.45);
    stepRail(t, 2, k);
    sectionText(t, 13.6, 17.6, '03', 'Scale to real units', 'Tap two points with a known distance, such as a ruler, and type it in millimetres.');
    const R = D.info.ruler;
    const mid = [(R.a[0] + R.b[0]) / 2, (R.a[1] + R.b[1]) / 2, (R.a[2] + R.b[2]) / 2];
    const tgt = [lerp(mid[0], 0, 0.35), lerp(mid[1], 0, 0.2), lerp(mid[2], 0, 0.35)];
    const cam = new Cam(tgt, 145 + (t - 13.6) * 4, 52, 0.46, 40, 390, 10);
    drawSplats(D.crop, cam, { clip: [900, 160, 900, 780] });
    glWindow(900, 160, 900, 780, cam, k, '3D viewer · scale');
    ctx.save(); rrect(900, 160, 900, 780, 26); ctx.clip();
    ctx.save(); ctx.globalAlpha = k;
    const pa = cam.project(R.a), pb = cam.project(R.b);
    const ka = E.outBack(prog(t, 14.2, 14.6)), kb = E.outBack(prog(t, 14.7, 15.1)), kl = E.inOut(prog(t, 15.1, 15.8));
    if (pa && pb) {
      if (kl > 0) {
        ctx.strokeStyle = COL.amber; ctx.lineWidth = 5; ctx.setLineDash([16, 10]);
        ctx.beginPath(); ctx.moveTo(pa[0], pa[1]); ctx.lineTo(lerp(pa[0], pb[0], kl), lerp(pa[1], pb[1], kl)); ctx.stroke(); ctx.setLineDash([]);
      }
      [[pa, ka, 'A', '#4DD0E1'], [pb, kb, 'B', '#F06292']].forEach(([p, kk, l, c]) => {
        if (kk <= 0) return;
        ctx.beginPath(); ctx.arc(p[0], p[1], 16 * kk, 0, Math.PI * 2); ctx.fillStyle = c; ctx.fill();
        ctx.lineWidth = 4; ctx.strokeStyle = '#fff'; ctx.stroke();
        text(l, p[0], p[1] - 30, { size: 30, weight: 800, align: 'center', alpha: clamp(kk) });
      });
      const lk = E.outExpo(prog(t, 15.6, 16.3));
      if (lk > 0) {
        const mx = (pa[0] + pb[0]) / 2, my = (pa[1] + pb[1]) / 2 - 70;
        panel(mx - 130, my - 50, 260, 84, { alpha: lk, fill: 'rgba(10,20,16,0.82)', stroke: 'rgba(255,200,107,0.7)' });
        text('147 mm', mx, my + 10, { size: 48, weight: 800, display: true, align: 'center', color: COL.amber, alpha: lk });
      }
    }
    ctx.restore();
    const sk = E.outExpo(prog(t, 16.2, 16.9));
    text(`scale × ${D.info.scale.toFixed(4)}  ·  model now in real millimetres`, 120, 640, { size: 28, weight: 600, color: COL.amber, alpha: sk });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 17.4-22.2  segment: box + lasso + categories
  if (t > 17.3 && t < 22.3) {
    const k = env(t, 17.4, 22.2, 0.6, 0.5);
    stepRail(t, 3, k);
    sectionText(t, 17.4, 22.2, '04', 'Segment in 3D', 'Select each object with a box or a lasso and give it a category: plant, weed, pot …');
    const cam = new Cam(D.plantCenter.map((v, i) => i === 1 ? v - 0.03 : v), 25 + (t - 17.4) * 8, 24, 0.55, 36, 360, 40);
    const kp = E.inOut(prog(t, 18.6, 19.3)), kpot = E.inOut(prog(t, 20.2, 20.9));
    const gp = hex(COL.plant), gpot = hex(COL.pot);
    drawSplats(D.crop, cam, {
      mod: (i, s) => {
        const l = D.labels[i];
        if (l === 0) { s[12] *= lerp(1, 0.25, prog(t, 18.0, 18.6)); return; }
        const c = l === 1 ? gp : gpot, m = (l === 1 ? kp : kpot) * 0.55;
        s[9] = lerp(s[9], c[0], m); s[10] = lerp(s[10], c[1], m); s[11] = lerp(s[11], c[2], m);
      },
    });
    blitGL(k, cam);
    ctx.save(); ctx.globalAlpha = k;
    const segs = D.info.segments;
    if (segs[0] && segs[0].box) box3(cam, segs[0].box, COL.yellow, 3, 1 - prog(t, 19.6, 20.1), E.inOut(prog(t, 17.9, 18.7)));
    // lasso around the pot (projected outline of the pot box, drawn like a finger stroke)
    if (segs[1] && segs[1].box) {
      const c = boxCorners(segs[1].box).map(p => cam.project(p)).filter(Boolean);
      if (c.length) {
        const cx = c.reduce((s, p) => s + p[0], 0) / c.length, cy = c.reduce((s, p) => s + p[1], 0) / c.length;
        const rx = Math.max(...c.map(p => Math.abs(p[0] - cx))) * 1.05, ry = Math.max(...c.map(p => Math.abs(p[1] - cy))) * 0.95;
        const lk = E.inOut(prog(t, 19.5, 20.3)), fade = 1 - prog(t, 21.0, 21.5);
        if (lk > 0 && fade > 0) {
          ctx.beginPath();
          for (let a = 0; a <= lk * Math.PI * 2 + 1e-6; a += 0.05) {
            const wob = 1 + 0.04 * Math.sin(a * 5 + 1) + 0.02 * Math.sin(a * 11);
            const x = cx + rx * wob * Math.cos(a - Math.PI / 2), y = cy + ry * wob * Math.sin(a - Math.PI / 2);
            if (a === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
          }
          ctx.strokeStyle = `rgba(102,187,106,${fade})`; ctx.lineWidth = 5; ctx.stroke();
        }
      }
    }
    // category chips
    const c1 = E.outExpo(prog(t, 19.0, 19.6)), c2 = E.outExpo(prog(t, 20.7, 21.3));
    if (c1 > 0) chip(`●  Plant 1 · ${D.labels.filter(l => l === 1).length.toLocaleString('en-US')} splats`, 120, 600, { alpha: c1, color: '#9BE7A0', stroke: 'rgba(102,187,106,0.8)', fill: 'rgba(102,187,106,0.16)' });
    if (c2 > 0) chip(`●  Pot 1 · ${D.labels.filter(l => l === 2).length.toLocaleString('en-US')} splats`, 120, 670, { alpha: c2, color: '#FF9A90', stroke: 'rgba(239,83,80,0.8)', fill: 'rgba(239,83,80,0.16)' });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 22.0-26.9  measure: surface + hull + numbers
  if (t > 21.9 && t < 27.0) {
    const k = env(t, 22.0, 26.9, 0.6, 0.5);
    stepRail(t, 4, k);
    sectionText(t, 22.0, 26.9, '05', 'Measure traits', null);
    const m = D.plantMesh;
    const cam = new Cam(D.plantCenter, 210 + (t - 22) * 12, 20, 0.36, 36, 330, 30);
    const sweep = lerp(m.lo[1] - 0.005, m.hi[1] + 0.005, E.inOut(prog(t, 22.3, 23.8)));
    drawMesh(m, cam, { color: [0.36, 0.78, 0.48], clipY: sweep });
    blitGL(k, cam);
    ctx.save(); ctx.globalAlpha = k;
    // convex hull wireframe
    const hk = E.inOut(prog(t, 23.9, 24.6));
    if (hk > 0) {
      ctx.strokeStyle = `rgba(108,184,255,${0.55 * hk})`; ctx.lineWidth = 1.4; ctx.beginPath();
      const h = D.hull;
      for (let i = 0; i < h.length; i += 6) {
        const p = cam.project([h[i], h[i + 1], h[i + 2]]), q = cam.project([h[i + 3], h[i + 4], h[i + 5]]);
        if (p && q) { ctx.moveTo(p[0], p[1]); ctx.lineTo(q[0], q[1]); }
      }
      ctx.stroke();
    }
    // height bar
    const top = cam.project([D.plantCenter[0], m.hi[1], D.plantCenter[2]]), bot = cam.project([D.plantCenter[0], m.lo[1], D.plantCenter[2]]);
    const plant = T()[0];
    const bk = E.inOut(prog(t, 23.6, 24.2));
    if (top && bot && bk > 0) {
      const x = Math.max(top[0], bot[0]) + 230;
      ctx.strokeStyle = COL.amber; ctx.lineWidth = 3;
      ctx.beginPath(); ctx.moveTo(x, bot[1]); ctx.lineTo(x, lerp(bot[1], top[1], bk)); ctx.stroke();
      ctx.beginPath(); ctx.moveTo(x - 14, bot[1]); ctx.lineTo(x + 14, bot[1]); ctx.stroke();
      if (bk >= 1) { ctx.beginPath(); ctx.moveTo(x - 14, top[1]); ctx.lineTo(x + 14, top[1]); ctx.stroke(); }
      text(`${fmt(plant.height_cm)} cm`, x + 24, (top[1] + bot[1]) / 2 + 12, { size: 34, weight: 800, color: COL.amber, alpha: bk });
    }
    // numbers
    const rows = [
      ['HEIGHT', plant.height_cm, 'cm', COL.amber],
      ['SURFACE AREA', plant.surface_area_cm2, 'cm²', COL.text],
      ['CONVEX HULL VOLUME', plant.hull_volume_cm3, 'cm³', COL.blue],
      ['ONE-SIDED LEAF AREA', plant.leaf_area_one_side_cm2, 'cm²', COL.green],
    ];
    rows.forEach((r, i) => {
      const kk = prog(t, 23.0 + i * 0.35, 24.6 + i * 0.35);
      if (kk <= 0) return;
      ctx.save(); ctx.globalAlpha *= E.out(clamp(kk * 3));
      counter(r[0], r[1], r[2], 120 + (i % 2) * 380, 470 + Math.floor(i / 2) * 160, kk, r[3]);
      ctx.restore();
    });
    text('per segment and per category · saved as CSV', 120, 820, { size: 28, weight: 600, color: COL.dim, alpha: prog(t, 24.8, 25.4) });
    ctx.restore();
  }

  // ---------------------------------------------------------------- 26.7-30  end card
  if (t > 26.6) {
    const k = E.out(prog(t, 26.7, 27.4));
    ctx.save(); ctx.globalAlpha = k;
    // the app itself: three real screens fan out on the right
    const fan = [['01_home', -0.12, 1345, 40], ['16_viewer_scaled', 0, 1532, 0], ['22_traits_top', 0.12, 1720, 40]];
    fan.forEach(([name, rot, cx, dy], i) => {
      const fk = E.outExpo(prog(t, 26.9 + i * 0.18, 27.9 + i * 0.18));
      if (fk <= 0) return;
      ctx.save(); ctx.globalAlpha *= fk;
      phone(D.shots[name] || null, cx, 560 + dy + (1 - fk) * 120, 740, { rot: rot * fk });
      ctx.restore();
    });
    if (D.logo) ctx.drawImage(D.logo, 122, 92, 140, 140);
    text('SasyaMetric', 120, 360, { size: 120, weight: 800, display: true });
    text('Capture · Reconstruct · Scale · Segment · Measure — all on the phone', 124, 425, { size: 30, weight: 500, color: COL.green });
    const dk = E.outExpo(prog(t, 27.2, 28.0));
    ctx.globalAlpha = k * dk;
    text('DEVELOPED BY', 124, 540, { size: 22, weight: 700, color: COL.faint, letter: 4 });
    text('Joe Johnson, PhD', 124, 596, { size: 48, weight: 700, display: true });
    text('Texas A&M University', 124, 646, { size: 32, weight: 500, color: COL.dim });
    text('joe4robotics@gmail.com', 124, 696, { size: 30, weight: 500, color: COL.green });
    const pk = E.outExpo(prog(t, 27.8, 28.6));
    ctx.globalAlpha = k * pk;
    text('PUBLICATION', 124, 790, { size: 22, weight: 700, color: COL.faint, letter: 4 });
    para('Johnson, Gyawali & Bagavathiannan (2026). Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology of shoot and root structures in complex mixed-species systems. Smart Agricultural Technology.',
      124, 832, 860, { size: 24, weight: 400, color: COL.dim, lh: 34 });
    ctx.restore();
    fadeBlack(E.inOut(prog(t, 29.4, 30)));
  }
  vignette();
});
