'use strict';
// ================================================================================================
// Video 2: step-by-step tutorial (< 5 min). One scene per chapter; the background runs on the global clock so
// cuts between scene files are seamless.
// ================================================================================================

const TUT = [
  ['t01_intro', 12], ['t02_overview', 16], ['t03_home', 16], ['t04_setup', 20], ['t05_capture', 22], ['t06_arcore', 15],
  ['t07_train', 21], ['t08_gs', 25], ['t09_crop', 19], ['t10_scale', 27], ['t11_segment', 31], ['t12_traits', 30],
  ['t13_export', 14], ['t14_outro', 15],
];
const TUT_START = {}; { let a = 0; for (const [n, d] of TUT) { TUT_START[n] = a; a += d; } TUT_START._total = a; }
const CHAPTERS = [['Start', 't01_intro'], ['Capture', 't04_setup'], ['Train', 't07_train'], ['Crop', 't09_crop'], ['Scale', 't10_scale'],
  ['Segment', 't11_segment'], ['Traits', 't12_traits'], ['Export', 't13_export']];

function chapterOf(name) { let c = 0; CHAPTERS.forEach(([_, s], i) => { if (TUT_START[s] <= TUT_START[name]) c = i; }); return c; }

// common frame: background on the global clock, progress bar, chapter rail, fade in / out at the scene edges
function tutBase(name, t, dur, draw) {
  const g = TUT_START[name] + t;
  background(g);
  const fade = Math.min(E.out(prog(t, 0, 0.45)), 1 - E.inOut(prog(t, dur - 0.4, dur)));
  ctx.save(); ctx.globalAlpha = fade; draw(); ctx.restore();
  // progress line + chapter rail
  const ch = chapterOf(name);
  ctx.fillStyle = 'rgba(255,255,255,0.08)'; ctx.fillRect(0, 0, W, 5);
  ctx.fillStyle = COL.green; ctx.fillRect(0, 0, W * g / TUT_START._total, 5);
  if (name !== 't01_intro' && name !== 't14_outro') {
    let x = W - 40;
    for (let i = CHAPTERS.length - 1; i >= 0; i--) {
      const s = CHAPTERS[i][0], on = i === ch, w = measure(s, { size: 20, weight: on ? 700 : 500 });
      x -= w;
      text(s, x, 52, { size: 20, weight: on ? 700 : 500, color: on ? COL.green : i < ch ? 'rgba(242,247,243,0.55)' : 'rgba(242,247,243,0.3)' });
      if (on) { ctx.fillStyle = COL.green; ctx.fillRect(x, 62, w, 3); }
      x -= 30;
    }
  }
  vignette();
}

// chapter heading (top-left)
function heading(t, label, title, o = {}) {
  const x = o.x ?? 110, y = o.y ?? 150;
  const k = E.outExpo(prog(t, 0.1, 0.9));
  ctx.fillStyle = COL.green; ctx.fillRect(x, y - 30, 48 * k, 4);
  text(label, x + 62, y - 20, { size: 22, weight: 700, color: COL.green, letter: 4, alpha: k });
  rise(title, x, y + 50, t, 0.2, { size: o.size || 60, weight: 800, display: true, per: 0.06 });
}

// numbered steps; each appears at its time, the latest is bright, earlier ones dim
function steps(t, list, x = 110, y = 300, w = 700, o = {}) {
  let yy = y;
  const size = o.size || 30, lh = size * 1.38;
  let cur = -1; list.forEach(([at], i) => { if (t >= at) cur = i; });
  list.forEach(([at, str], i) => {
    if (o.last && i <= cur - o.last) return; // older steps scroll away
    const k = E.outExpo(prog(t, at, at + 0.7));
    if (k <= 0) { return; }
    const next = list[i + 1];
    const current = !next || t < next[0];
    ctx.save(); ctx.globalAlpha *= k * (current ? 1 : 0.55);
    const cx = x + 20, cy = yy - size * 0.35;
    ctx.beginPath(); ctx.arc(cx, cy, 19, 0, Math.PI * 2);
    ctx.fillStyle = current ? COL.green : 'rgba(123,228,149,0.22)'; ctx.fill();
    text(String(i + 1), cx, cy + 8, { size: 22, weight: 800, align: 'center', color: current ? '#07210f' : COL.green });
    const h = para(str, x + 58 + (1 - k) * 20, yy, w - 58, { size, weight: current ? 500 : 400, color: COL.text, lh });
    ctx.restore();
    yy += Math.max(h, lh) + (o.gap ?? 22);
  });
  return yy;
}

// a "how it works" note box
function note(t, at, title, body, x, y, w, o = {}) {
  const k = E.outExpo(prog(t, at, at + 0.8));
  if (k <= 0) return 0;
  ctx.save(); ctx.globalAlpha *= k;
  const size = o.size || 26, lh = size * 1.42;
  ctx.font = fontOf({ size }); // measure height first
  const tmpH = (() => { let n = 0; for (const raw of body.split('\n')) { let line = ''; for (const wd of raw.split(' ')) { const tst = line ? line + ' ' + wd : wd; if (measure(tst, { size }) > w - 56 && line) { n++; line = wd; } else line = tst; } n++; } return n * lh; })();
  const h = tmpH + 84;
  panel(x, y + (1 - k) * 20, w, h, { fill: o.fill || 'rgba(108,184,255,0.08)', stroke: o.stroke || 'rgba(108,184,255,0.35)', r: 20 });
  text(title, x + 28, y + 46 + (1 - k) * 20, { size: 22, weight: 700, color: o.color || COL.blue, letter: 2 });
  para(body, x + 28, y + 88 + (1 - k) * 20, w - 56, { size, color: COL.dim, lh });
  ctx.restore();
  return h;
}

// phone showing a screenshot (or a clip frame); missing captures draw a labelled placeholder
function shotImg(name, tt) {
  if (D.clips[name] && D.clips[name].length) {
    const fr = D.clips[name]; return fr[clamp(Math.floor(tt * FPS), 0, fr.length - 1)];
  }
  return D.shots[name] || null;
}
function phoneAt(name, tt, cx, cy, h, o = {}) {
  const img = shotImg(name, tt);
  return phone(img, cx, cy, h, {
    ...o, overlay: img ? o.overlay : (x, y, w, hh) => {
      ctx.fillStyle = '#16201b'; ctx.fillRect(x, y, w, hh);
      text(name, x + w / 2, y + hh / 2, { size: 22, color: COL.faint, align: 'center' });
    },
  });
}
// crossfade between phone screens: list of [time, name]; returns the screen rect
function phoneSeq(t, seq, cx, cy, h, o = {}) {
  let cur = 0;
  seq.forEach(([at], i) => { if (t >= at) cur = i; });
  const [at, name] = seq[cur];
  const k = E.inOut(prog(t, at, at + 0.45));
  let rect;
  if (cur > 0 && k < 1) {
    const [pat, pname] = seq[cur - 1];
    rect = phoneAt(pname, t - pat, cx, cy, h, o);
    ctx.save(); ctx.beginPath(); ctx.rect(rect.x, rect.y, rect.w, rect.h); ctx.clip();
    ctx.globalAlpha *= k;
    const img = shotImg(name, t - at);
    if (img) ctx.drawImage(img, rect.x, rect.y, rect.w, rect.h);
    ctx.restore();
  } else rect = phoneAt(name, t - at, cx, cy, h, o);
  return rect;
}
// magnified part of the phone screen (u0..u1, v0..v1 as fractions), shown at (x, y) with width w, linked to the phone
function zoom(t, at, until, name, rect, u0, v0, u1, v1, x, y, w, o = {}) {
  const k = Math.min(E.outExpo(prog(t, at, at + 0.7)), 1 - E.inOut(prog(t, until - 0.4, until)));
  if (k <= 0) return;
  const img = shotImg(name, t - (o.clipStart ?? at));
  const h = w * ((v1 - v0) * 2424) / ((u1 - u0) * 1080);
  ctx.save(); ctx.globalAlpha *= k;
  // source frame on the phone
  const sx = rect.x + u0 * rect.w, sy = rect.y + v0 * rect.h, sw = (u1 - u0) * rect.w, sh = (v1 - v0) * rect.h;
  ctx.strokeStyle = o.color || COL.amber; ctx.lineWidth = 3; rrect(sx, sy, sw, sh, 8); ctx.stroke();
  // connector
  ctx.strokeStyle = 'rgba(255,200,107,0.45)'; ctx.lineWidth = 2; ctx.setLineDash([6, 6]);
  ctx.beginPath(); ctx.moveTo(x < sx ? sx : sx + sw, sy + sh / 2); ctx.lineTo(x < sx ? x + w : x, y + h / 2); ctx.stroke(); ctx.setLineDash([]);
  // the magnified panel
  const s = 0.9 + 0.1 * E.outBack(clamp(k));
  const cx = x + w / 2, cy = y + h / 2;
  ctx.translate(cx, cy); ctx.scale(s, s); ctx.translate(-cx, -cy);
  ctx.shadowColor = 'rgba(0,0,0,0.6)'; ctx.shadowBlur = 40; ctx.shadowOffsetY = 14;
  rrect(x, y, w, h, 16); ctx.fillStyle = '#111'; ctx.fill(); ctx.shadowColor = 'transparent';
  ctx.save(); rrect(x, y, w, h, 16); ctx.clip();
  if (img) ctx.drawImage(img, u0 * img.width, v0 * img.height, (u1 - u0) * img.width, (v1 - v0) * img.height, x, y, w, h);
  ctx.restore();
  rrect(x, y, w, h, 16); ctx.strokeStyle = o.color || COL.amber; ctx.lineWidth = 3; ctx.stroke();
  if (o.label) chip(o.label, x, y - 52, { size: 20, fill: 'rgba(255,200,107,0.15)', stroke: 'rgba(255,200,107,0.6)', color: COL.amber });
  ctx.restore();
}
// a tap indicator on the phone screen
function tap(t, at, rect, u, v, o = {}) {
  const k = prog(t, at, at + 0.9);
  if (k <= 0 || k >= 1) return;
  const x = rect.x + u * rect.w, y = rect.y + v * rect.h;
  ctx.save();
  ctx.globalAlpha = 1 - k; ctx.strokeStyle = '#fff'; ctx.lineWidth = 4;
  ctx.beginPath(); ctx.arc(x, y, 18 + 40 * E.out(k), 0, Math.PI * 2); ctx.stroke();
  ctx.globalAlpha = 0.6 * (1 - k); ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(x, y, 18, 0, Math.PI * 2); ctx.fill();
  ctx.restore();
}

// camera at a real keyframe pose (for render-vs-photo comparisons)
class PoseCam extends Cam {
  constructor(i, ox = 0, oy = 0) {
    super([0, 0, 0], 0, 0, 1, 2 * Math.atan(540 / 1403.46) * 180 / Math.PI, ox, oy);
    this.c = D.cams.subarray(12 * i, 12 * i + 12);
  }
  eye() { return [this.c[0], this.c[1], this.c[2]]; }
  view() {
    const c = this.c, e = [c[0], c[1], c[2]], r = [c[3], c[4], c[5]], u = [c[6], c[7], c[8]], f = [c[9], c[10], c[11]];
    const d = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    return [r[0], r[1], r[2], -d(r, e), u[0], u[1], u[2], -d(u, e), -f[0], -f[1], -f[2], d(f, e), 0, 0, 0, 1];
  }
}

// ------------------------------------------------------------------------------------------------ small vector icons
function icon(kind, x, y, s, color, alpha = 1) {
  ctx.save(); ctx.globalAlpha *= alpha; ctx.strokeStyle = color; ctx.fillStyle = color; ctx.lineWidth = s * 0.07; ctx.lineJoin = 'round'; ctx.lineCap = 'round';
  ctx.translate(x, y); ctx.scale(s / 100, s / 100); ctx.lineWidth = 7;
  if (kind === 'camera') { rrect(-40, -26, 80, 56, 12); ctx.stroke(); ctx.beginPath(); ctx.arc(0, 2, 16, 0, Math.PI * 2); ctx.stroke(); ctx.fillRect(-18, -36, 24, 10); }
  if (kind === 'cube') {
    ctx.beginPath(); ctx.moveTo(0, -40); ctx.lineTo(36, -20); ctx.lineTo(36, 22); ctx.lineTo(0, 42); ctx.lineTo(-36, 22); ctx.lineTo(-36, -20); ctx.closePath(); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(-36, -20); ctx.lineTo(0, 0); ctx.lineTo(36, -20); ctx.moveTo(0, 0); ctx.lineTo(0, 42); ctx.stroke();
  }
  if (kind === 'ruler') {
    ctx.save(); ctx.rotate(-0.5); rrect(-46, -14, 92, 28, 5); ctx.stroke();
    for (let i = -34; i <= 34; i += 12) { ctx.beginPath(); ctx.moveTo(i, -14); ctx.lineTo(i, i % 24 === 2 ? 2 : -4); ctx.stroke(); }
    ctx.restore();
  }
  if (kind === 'lasso') {
    ctx.setLineDash([10, 9]); ctx.beginPath(); ctx.ellipse(0, -6, 38, 28, -0.2, 0, Math.PI * 2); ctx.stroke(); ctx.setLineDash([]);
    ctx.beginPath(); ctx.moveTo(22, 18); ctx.quadraticCurveTo(30, 40, 12, 44); ctx.stroke();
  }
  if (kind === 'chart') { [[-32, 20], [-8, 38], [16, 56]].forEach(([bx, bh]) => { ctx.fillRect(bx, 34 - bh, 16, bh); }); ctx.beginPath(); ctx.moveTo(-42, 36); ctx.lineTo(42, 36); ctx.stroke(); }
  if (kind === 'crop') { ctx.beginPath(); ctx.moveTo(-26, -42); ctx.lineTo(-26, 26); ctx.lineTo(42, 26); ctx.moveTo(-42, -26); ctx.lineTo(26, -26); ctx.lineTo(26, 42); ctx.stroke(); }
  if (kind === 'export') { ctx.beginPath(); ctx.moveTo(0, -40); ctx.lineTo(0, 16); ctx.moveTo(-18, -2); ctx.lineTo(0, 16); ctx.lineTo(18, -2); ctx.stroke(); rrect(-40, 4, 80, 38, 8); ctx.stroke(); }
  if (kind === 'phone') { rrect(-26, -44, 52, 88, 10); ctx.stroke(); ctx.beginPath(); ctx.moveTo(-8, 34); ctx.lineTo(8, 34); ctx.stroke(); }
  ctx.restore();
}

// ================================================================================================ scenes
const tut = (name, draw) => scene(name, TUT.find(x => x[0] === name)[1], t => {
  const dur = TUT.find(x => x[0] === name)[1];
  tutBase(name, t, dur, () => draw(t, dur));
});

// ---------------------------------------------------------------------------------------- 1 intro
tut('t01_intro', (t, dur) => {
  const P = prep();
  const cam = new Cam(D.plantCenter, 40 + t * 9, 16, 0.55, 36, 470, 30);
  drawSplats(D.crop, cam, {
    mod: (i, s) => {
      if (D.labels[i] === 0) return false;
      const k = E.outExpo(prog(t, 0.3 + P.delay[i], 1.7 + P.delay[i]));
      const R = 0.35 * (1 - k);
      s[0] += P.dir[3 * i] * R; s[1] += P.dir[3 * i + 1] * R; s[2] += P.dir[3 * i + 2] * R;
      s[12] *= k; const g = 0.18 + 0.82 * k; for (let j = 3; j < 9; j++) s[j] *= g * g;
    },
  });
  blitGL(1, cam);
  const lk = E.out(prog(t, 0.3, 1.1));
  if (D.logo && lk > 0) { ctx.save(); ctx.globalAlpha *= lk; ctx.drawImage(D.logo, 104, 160, 120, 120); ctx.restore(); }
  text('SASYAMETRIC · STEP-BY-STEP GUIDE', 110, 330, { size: 24, weight: 700, color: COL.green, letter: 5, alpha: E.out(prog(t, 0.5, 1.3)) });
  rise('From a phone video', 104, 430, t, 0.8, { size: 84, weight: 800, display: true, per: 0.07 });
  rise('to plant traits', 104, 530, t, 1.2, { size: 84, weight: 800, display: true, per: 0.07, color: COL.green });
  text('WHAT YOU NEED', 110, 660, { size: 22, weight: 700, color: COL.faint, letter: 3, alpha: E.out(prog(t, 2.6, 3.2)) });
  const needs = ['Android 11+ phone with ARCore (tested: Pixel 9)', 'A potted plant and a ruler', 'About 30 minutes (mostly training)', 'Optional: a PC for exporting results'];
  needs.forEach((s, i) => {
    const k = E.outExpo(prog(t, 3.0 + i * 0.5, 3.8 + i * 0.5));
    if (k <= 0) return;
    ctx.save(); ctx.globalAlpha *= k;
    ctx.fillStyle = COL.green; ctx.beginPath(); ctx.arc(122, 712 + i * 56 - 9, 6, 0, Math.PI * 2); ctx.fill();
    text(s, 146 + (1 - k) * 20, 712 + i * 56, { size: 30, weight: 500, color: COL.text });
    ctx.restore();
  });
});

// ---------------------------------------------------------------------------------------- 2 overview
tut('t02_overview', (t, dur) => {
  heading(t, 'OVERVIEW', 'Five steps, all on the phone');
  const nodes = [
    ['camera', 'Capture', 'Walk around the plant with ARCore (≤ 120 s)'],
    ['cube', 'Reconstruct', '3D Gaussian Splatting trains on the phone GPU'],
    ['ruler', 'Scale', 'Two points + their real distance in mm'],
    ['lasso', 'Segment', 'Box and lasso, with categories'],
    ['chart', 'Measure', 'Height, volume, surface area, convex hull, leaf area'],
  ];
  const x0 = 220, gap = 370, y = 520;
  nodes.forEach(([ic, title, sub], i) => {
    const at = 1.0 + i * 1.6, k = E.outBack(prog(t, at, at + 0.7)), on = t >= at;
    const x = x0 + i * gap;
    if (i < nodes.length - 1) {
      const lk = E.inOut(prog(t, at + 0.5, at + 1.5));
      ctx.strokeStyle = 'rgba(123,228,149,0.35)'; ctx.lineWidth = 4;
      ctx.beginPath(); ctx.moveTo(x + 95, y); ctx.lineTo(x + 95 + (gap - 190) * lk, y); ctx.stroke();
      // flowing dot
      if (t > at + 1.5) { const ph = ((t - at) * 0.8) % 1; ctx.fillStyle = COL.green; ctx.beginPath(); ctx.arc(x + 95 + (gap - 190) * ph, y, 7, 0, Math.PI * 2); ctx.fill(); }
    }
    if (k <= 0) return;
    ctx.save(); ctx.globalAlpha *= clamp(k);
    ctx.translate(x, y); ctx.scale(k, k); ctx.translate(-x, -y);
    ctx.beginPath(); ctx.arc(x, y, 92, 0, Math.PI * 2); ctx.fillStyle = 'rgba(123,228,149,0.10)'; ctx.fill();
    ctx.lineWidth = 3; ctx.strokeStyle = on ? COL.green : 'rgba(255,255,255,0.2)'; ctx.stroke();
    icon(ic, x, y, 96, COL.green);
    ctx.restore();
    const tk = E.outExpo(prog(t, at + 0.2, at + 1.0));
    ctx.save(); ctx.globalAlpha *= tk;
    text(`${i + 1}`, x, y - 120, { size: 26, weight: 800, align: 'center', color: COL.green });
    text(title, x, y + 150, { size: 36, weight: 700, display: true, align: 'center' });
    ctx.restore();
    ctx.save(); ctx.globalAlpha *= tk;
    const words = sub.split(' '); let line = '', ly = y + 196;
    for (const w of words) { const tst = line ? line + ' ' + w : w; if (measure(tst, { size: 24 }) > 320 && line) { text(line, x, ly, { size: 24, color: COL.dim, align: 'center' }); line = w; ly += 34; } else line = tst; }
    text(line, x, ly, { size: 24, color: COL.dim, align: 'center' });
    ctx.restore();
  });
  // on-device band
  const bk = E.outExpo(prog(t, 9.6, 10.4));
  if (bk > 0) {
    panel(110, 860, 1700, 110, { alpha: bk, fill: 'rgba(123,228,149,0.08)', stroke: 'rgba(123,228,149,0.35)' });
    icon('phone', 180, 915, 70, COL.green, bk);
    text('Everything runs on the phone: no internet, no cloud. Results are saved as CSV and 3D files.', 240, 925, { size: 32, weight: 500, alpha: bk });
  }
});

// blit the GL layer scaled into a rectangle (with rounded clip + frame)
function glInto(x, y, w, h, label, o = {}) {
  ctx.save();
  ctx.shadowColor = 'rgba(0,0,0,0.55)'; ctx.shadowBlur = 40; ctx.shadowOffsetY = 14;
  rrect(x, y, w, h, 20); ctx.fillStyle = o.fill || 'rgba(6,12,10,0.94)'; ctx.fill(); ctx.shadowColor = 'transparent';
  ctx.save(); rrect(x, y, w, h, 20); ctx.clip();
  const sw = o.sw || W, sh = o.sh || H, sx = o.sx ?? (W - sw) / 2, sy = o.sy ?? (H - sh) / 2;
  ctx.drawImage(glc, sx, sy, sw, sh, x, y, w, h);
  ctx.restore();
  rrect(x, y, w, h, 20); ctx.lineWidth = 1.5; ctx.strokeStyle = 'rgba(255,255,255,0.16)'; ctx.stroke();
  if (label) chip(label, x + 18, y + 16, { size: 20, fill: 'rgba(0,0,0,0.5)', stroke: 'rgba(255,255,255,0.2)', color: COL.text, weight: 600 });
  ctx.restore();
}
function imgInto(img, x, y, w, h, label) {
  ctx.save();
  ctx.shadowColor = 'rgba(0,0,0,0.55)'; ctx.shadowBlur = 40; ctx.shadowOffsetY = 14;
  rrect(x, y, w, h, 20); ctx.fillStyle = '#000'; ctx.fill(); ctx.shadowColor = 'transparent';
  ctx.save(); rrect(x, y, w, h, 20); ctx.clip(); if (img) ctx.drawImage(img, x, y, w, h); ctx.restore();
  rrect(x, y, w, h, 20); ctx.lineWidth = 1.5; ctx.strokeStyle = 'rgba(255,255,255,0.16)'; ctx.stroke();
  if (label) chip(label, x + 18, y + 16, { size: 20, fill: 'rgba(0,0,0,0.5)', stroke: 'rgba(255,255,255,0.2)', color: COL.text, weight: 600 });
  ctx.restore();
}
const nearestPhoto = i => { const k = Math.min(299, Math.round(i / 20) * 20); return [k === 300 ? 299 : k, D.photos[k] || D.photos[299]]; };

// ---------------------------------------------------------------------------------------- 6 how ARCore helps
tut('t06_arcore', (t, dur) => {
  heading(t, 'HOW IT WORKS · CAMERA TRACKING', 'Every photo knows where it was taken');
  // left: a real keyframe with the tracked feature points projected into it
  const fi = Math.floor(clamp((t - 1.0) / (dur - 2.0)) * 299);
  const [k, ph] = nearestPhoto(fi);
  const x = 110, y = 270, w = 800, h = 450;
  const pk = E.outExpo(prog(t, 0.6, 1.4));
  ctx.save(); ctx.globalAlpha *= pk;
  imgInto(ph, x, y, w, h, `Keyframe ${k + 1} of 300`);
  const c = D.cams.subarray(12 * k, 12 * k + 12), P = D.points;
  ctx.save(); rrect(x, y, w, h, 20); ctx.clip();
  const sc = w / 1920, show = E.out(prog(t, 1.6, 2.6));
  for (let i = 0; i < P.length; i += 6) {
    const dx = P[i] - c[0], dy = P[i + 1] - c[1], dz = P[i + 2] - c[2];
    const zc = dx * c[9] + dy * c[10] + dz * c[11]; if (zc < 0.05) continue;
    const xc = dx * c[3] + dy * c[4] + dz * c[5], yc = dx * c[6] + dy * c[7] + dz * c[8];
    const u = 951.25 + 1403.49 * xc / zc, v = 542.9 - 1403.46 * yc / zc;
    if (u < 0 || v < 0 || u > 1920 || v > 1080) continue;
    if (((i / 6) * 7919) % 1000 / 1000 > show) continue;
    ctx.fillStyle = 'rgba(123,228,149,0.8)'; ctx.beginPath(); ctx.arc(x + u * sc, y + v * sc, 2.4, 0, Math.PI * 2); ctx.fill();
  }
  ctx.restore();
  text('green dots: feature points ARCore tracks from frame to frame', x, y + h + 44, { size: 24, color: COL.dim });
  ctx.restore();
  // right: trajectory + sparse point cloud
  const cam = new Cam([0, 0.15, 0], 30 + t * 8, 34, 4.6, 38, 440, -10);
  const rk = E.outExpo(prog(t, 1.0, 1.8));
  ctx.save(); ctx.globalAlpha *= rk;
  panel(990, 270, 820, 450, { fill: 'rgba(0,0,0,0.35)', r: 20 });
  ctx.save(); rrect(990, 270, 820, 450, 20); ctx.clip();
  for (let i = 0; i < P.length; i += 6) {
    if (Math.hypot(P[i], P[i + 1], P[i + 2]) > 0.9) continue;
    const q = cam.project([P[i], P[i + 1], P[i + 2]]); if (!q) continue;
    ctx.fillStyle = `rgb(${P[i + 3] * 255 | 0},${P[i + 4] * 255 | 0},${P[i + 5] * 255 | 0})`; ctx.fillRect(q[0] - 2, q[1] - 2, 4, 4);
  }
  ctx.beginPath(); let first = true;
  for (let i = 0; i < 300; i++) { const q = cam.project([D.cams[12 * i], D.cams[12 * i + 1], D.cams[12 * i + 2]]); if (!q) continue; if (first) { ctx.moveTo(q[0], q[1]); first = false; } else ctx.lineTo(q[0], q[1]); }
  ctx.strokeStyle = 'rgba(123,228,149,0.55)'; ctx.lineWidth = 2.5; ctx.stroke();
  // current camera
  const cc = D.cams.subarray(12 * fi, 12 * fi + 12);
  const corner = (sx, sy) => [cc[0] + cc[9] * 0.09 + cc[3] * 0.065 * sx + cc[6] * 0.037 * sy, cc[1] + cc[10] * 0.09 + cc[4] * 0.065 * sx + cc[7] * 0.037 * sy, cc[2] + cc[11] * 0.09 + cc[5] * 0.065 * sx + cc[8] * 0.037 * sy];
  const q4 = [corner(-1, -1), corner(1, -1), corner(1, 1), corner(-1, 1)];
  for (let j = 0; j < 4; j++) { line3(cam, [cc[0], cc[1], cc[2]], q4[j], COL.amber, 3); line3(cam, q4[j], q4[(j + 1) % 4], COL.amber, 3); }
  ctx.restore();
  text('camera path (300 keyframes) + sparse 3D points', 990, 764, { size: 24, color: COL.dim });
  ctx.restore();
  // notes
  note(t, 3.2, 'VISUAL-INERTIAL ODOMETRY', 'ARCore combines the camera\'s feature points with the phone\'s motion sensors to get a position and direction for every frame, in metres.', 110, 790, 860, { size: 25 });
  note(t, 6.5, 'KEYFRAMES + DATASET', 'Sharp, well-spread frames are kept (300 here; blurry ones rejected) and saved with their poses as a COLMAP / Nerfstudio dataset for training.', 1010, 790, 800, { size: 25, fill: 'rgba(123,228,149,0.08)', stroke: 'rgba(123,228,149,0.35)', color: COL.green });
});

// ---------------------------------------------------------------------------------------- 8 how 3D Gaussian Splatting works
tut('t08_gs', (t, dur) => {
  heading(t, 'HOW IT WORKS · 3D GAUSSIAN SPLATTING', 'A plant made of tiny 3D Gaussians');
  // A: one Gaussian, anatomy (0 - 9 s)
  const ka = Math.min(E.outExpo(prog(t, 0.6, 1.4)), 1 - E.inOut(prog(t, 8.6, 9.2)));
  if (ka > 0) {
    ctx.save(); ctx.globalAlpha *= ka;
    const cx = 520, cy = 600, rot = 0.5 + 0.25 * Math.sin(t * 0.9), sx = 230 + 30 * Math.sin(t * 1.3), sy = 95 + 15 * Math.cos(t * 1.1);
    ctx.save(); ctx.translate(cx, cy); ctx.rotate(rot); ctx.scale(sx / 100, sy / 100);
    const g = ctx.createRadialGradient(0, 0, 0, 0, 0, 100);
    g.addColorStop(0, 'rgba(140,210,120,0.95)'); g.addColorStop(0.5, 'rgba(110,190,100,0.55)'); g.addColorStop(1, 'rgba(90,170,90,0)');
    ctx.fillStyle = g; ctx.beginPath(); ctx.arc(0, 0, 100, 0, Math.PI * 2); ctx.fill();
    ctx.restore();
    // axes of the ellipse
    ctx.strokeStyle = 'rgba(255,255,255,0.5)'; ctx.setLineDash([8, 8]); ctx.lineWidth = 2;
    ctx.beginPath(); ctx.moveTo(cx - Math.cos(rot) * sx, cy - Math.sin(rot) * sx); ctx.lineTo(cx + Math.cos(rot) * sx, cy + Math.sin(rot) * sx);
    ctx.moveTo(cx + Math.sin(rot) * sy, cy - Math.cos(rot) * sy); ctx.lineTo(cx - Math.sin(rot) * sy, cy + Math.cos(rot) * sy); ctx.stroke(); ctx.setLineDash([]);
    ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(cx, cy, 7, 0, Math.PI * 2); ctx.fill();
    const labels = [
      [1.6, 'Shape', '3D size and rotation (covariance)', cx + Math.sin(rot) * sy, cy - Math.cos(rot) * sy, 980, 400],
      [2.6, 'Position', 'x, y, z in metres', cx, cy, 980, 530],
      [3.6, 'Opacity', 'how much it hides what is behind', cx + Math.cos(rot) * sx * 0.55, cy + Math.sin(rot) * sx * 0.55, 980, 660],
      [4.6, 'Colour', 'red, green, blue (+ a view-dependent tint)', cx - Math.sin(rot) * sy * 0.6, cy + Math.cos(rot) * sy * 0.6, 980, 790],
    ];
    labels.forEach(([at, title, sub, ax, ay, lx, ly]) => {
      const k = E.outExpo(prog(t, at, at + 0.7)); if (k <= 0) return;
      ctx.save(); ctx.globalAlpha *= k;
      ctx.strokeStyle = 'rgba(255,200,107,0.7)'; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(ax, ay); ctx.lineTo(lx - 20, ly - 12); ctx.stroke();
      ctx.fillStyle = COL.amber; ctx.beginPath(); ctx.arc(ax, ay, 6, 0, Math.PI * 2); ctx.fill();
      text(title, lx, ly, { size: 36, weight: 700, display: true, color: COL.amber });
      text(sub, lx, ly + 40, { size: 26, color: COL.dim });
      ctx.restore();
    });
    ctx.restore();
  }
  // B: many Gaussians form the plant (8.6 - 15 s)
  const kb = Math.min(E.outExpo(prog(t, 8.8, 9.6)), 1 - E.inOut(prog(t, 14.6, 15.2)));
  if (kb > 0) {
    const grow = E.inOut(prog(t, 10.6, 13.0));
    const cam = new Cam(D.plantCenter, 60 + t * 6, 18, 0.42, 36, 460, 60);
    drawSplats(D.crop, cam, { mod: (i, s) => { if (D.labels[i] !== 1) return false; const g = 0.16 + 0.84 * grow; for (let j = 3; j < 9; j++) s[j] *= g * g; s[12] = Math.min(1, s[12] * (1 + 2 * (1 - grow))); } });
    blitGL(kb, cam);
    ctx.save(); ctx.globalAlpha *= kb;
    text(grow < 0.5 ? 'Each blob is one Gaussian …' : '… together they form the plant', 110, 470, { size: 44, weight: 700, display: true });
    para(`${D.labels.filter(l => l === 1).length.toLocaleString('en-US')} Gaussians in this plant; ${D.info.train.splats.toLocaleString('en-US')} in the whole scene. Seen from any angle, they blend into a photo-like image.`, 110, 540, 700, { size: 30, color: COL.dim, lh: 44 });
    ctx.restore();
  }
  // C: training loop: render vs photo (14.6 - 25 s)
  const kc = E.outExpo(prog(t, 14.8, 15.6));
  if (kc > 0) {
    const tr = E.inOut(prog(t, 16.0, 22.5));
    const fi = 120, pc = new PoseCam(fi);
    const P2 = prep();
    drawSplats(D.full, pc, {
      w: 960, h: 540,
      mod: (i, s) => {
        // early training: few, blurry Gaussians (it starts from ~5,000 tracked points and densifies)
        if ((P2.jit[3 * i] + 1) / 2 > Math.max(0.04, Math.pow(tr, 0.8))) return false;
        const a = Math.pow(0.012 * (1 - tr), 2); s[3] += a; s[6] += a; s[8] += a;
        const jj = 0.03 * (1 - tr); s[0] += P2.jit[3 * i] * jj; s[1] += P2.jit[3 * i + 1] * jj; s[2] += P2.jit[3 * i + 2] * jj;
        s[12] *= 0.3 + 0.7 * tr;
      },
    });
    ctx.save(); ctx.globalAlpha *= kc;
    imgInto(D.photos[fi], 110, 270, 700, 394, 'Photo (keyframe 121)');
    glInto(1110, 270, 700, 394, 'Render from the same viewpoint', { sx: 0, sy: 0, sw: 960, sh: 540 });
    // loop
    const lk = (t - 15.5) * 1.4;
    const steps3 = ['Render', 'Compare', 'Adjust'];
    steps3.forEach((s, i) => {
      const a = -Math.PI / 2 + i * 2 * Math.PI / 3, x = 960 + 92 * Math.cos(a), y = 470 + 92 * Math.sin(a);
      const on = Math.floor(lk) % 3 === i;
      ctx.beginPath(); ctx.arc(x, y, 44, 0, Math.PI * 2); ctx.fillStyle = on ? 'rgba(123,228,149,0.3)' : 'rgba(255,255,255,0.06)'; ctx.fill();
      ctx.strokeStyle = on ? COL.green : 'rgba(255,255,255,0.2)'; ctx.lineWidth = 2; ctx.stroke();
      text(s, x, y + 8, { size: 19, weight: 700, align: 'center', color: on ? COL.text : COL.dim });
    });
    const it = Math.round(6000 * tr);
    text(`step ${it.toLocaleString('en-US')} / 6,000`, 960, 625, { size: 30, weight: 800, display: true, align: 'center', color: COL.green });
    // loss curve
    const gx = 1110, gy = 720, gw = 700, gh = 110;
    panel(gx, gy, gw, gh + 40, { fill: 'rgba(255,255,255,0.04)' });
    ctx.beginPath();
    for (let i = 0; i <= 100 * tr; i++) { const u = i / 100, l = 0.08 + 0.85 * Math.exp(-u * 5) + 0.03 * Math.sin(u * 40) * Math.exp(-u * 3); const X = gx + 20 + u * (gw - 40), Y = gy + 15 + (1 - l) * gh; i === 0 ? ctx.moveTo(X, Y) : ctx.lineTo(X, Y); }
    ctx.strokeStyle = COL.amber; ctx.lineWidth = 3; ctx.stroke();
    text('difference between render and photo', gx + gw - 20, gy + gh + 28, { size: 20, color: COL.dim, align: 'right' });
    para('Every step renders the Gaussians from a photo\'s viewpoint, compares the render with the photo, and adjusts position, shape, opacity and colour to reduce the difference. Gaussians are split or removed as needed.',
      110, 740, 900, { size: 26, color: COL.dim, lh: 38 });
    ctx.restore();
    const nk = E.outExpo(prog(t, 21.6, 22.4));
    if (nk > 0) { ctx.save(); ctx.globalAlpha *= nk * kc; text('Engine: Brush (Rust + WebGPU) on the phone\'s Vulkan GPU · Standard: 6,000 steps ≈ 26 min (Pixel 9)', 110, 980, { size: 26, weight: 600, color: COL.green }); ctx.restore(); }
  }
});

// ---------------------------------------------------------------------------------------- 13 export to a PC
tut('t13_export', (t, dur) => {
  heading(t, 'EXPORT', 'Results off the phone');
  const tr = D.info.traits, pl = tr.segments[0], pot = tr.segments[1];
  const lines = [
    [0.8, '$ bash tools/pull_model.sh', COL.green],
    [1.6, `Pulled ${D.info.scan.scan_id}/run_20261124_004218`, COL.text],
    [2.0, `  segments: 2; ${(pl.splats + pot.splats).toLocaleString('en-US')} splats assigned`, COL.dim],
    [2.4, `  traits (${tr.voxel_mm} mm grid): traits.csv, traits_by_category.csv, traits.json, mesh_*.ply`, COL.dim],
    [2.8, `    ${pl.name}: height ${pl.height_cm.toFixed(1)} cm, surface area ${pl.surface_area_cm2.toFixed(1)} cm2; hull ${pl.hull_volume_cm3.toFixed(1)} cm3`, COL.text],
    [3.2, `    ${pot.name}: height ${pot.height_cm.toFixed(1)} cm, surface area ${pot.surface_area_cm2.toFixed(1)} cm2; hull ${pot.hull_volume_cm3.toFixed(1)} cm3`, COL.text],
    [4.4, '$ python3 tools/traits_check.py data/results/<scan>/app_<run> --traits', COL.green],
    [5.2, '  height_cm         10.14   phone   10.14   +0.0 %', COL.dim],
    [5.5, '  hull_volume_cm3 1027.04   phone 1018.21   +0.9 %', COL.dim],
  ];
  const x = 110, y = 270, w = 1100, h = 440;
  panel(x, y, w, h, { fill: 'rgba(0,0,0,0.55)', stroke: 'rgba(255,255,255,0.14)', alpha: E.out(prog(t, 0.4, 1.0)) });
  ctx.save(); ctx.beginPath(); ctx.rect(x, y, w, h); ctx.clip();
  lines.forEach(([at, s, c], i) => {
    const n = Math.floor(s.length * clamp((t - at) / (s.startsWith('$') ? 0.6 : 0.25)));
    if (n <= 0) return;
    ctx.save(); ctx.font = '500 19px DejaVu Sans Mono, monospace'; ctx.fillStyle = c; ctx.fillText(s.slice(0, n), x + 28, y + 50 + i * 44); ctx.restore();
  });
  ctx.restore();
  // file cards
  const files = [['traits.csv', 'one row per segment, all traits'], ['traits_by_category.csv', 'one row per category'], ['traits.json', 'values + method + settings'],
    ['seg_NN_<name>.ply', 'the segment\'s Gaussians (real units)'], ['mesh_NN_<name>.ply', 'measured surface (MeshLab, CloudCompare)']];
  files.forEach(([f, d], i) => {
    const k = E.outExpo(prog(t, 6.0 + i * 0.4, 6.8 + i * 0.4)); if (k <= 0) return;
    ctx.save(); ctx.globalAlpha *= k;
    panel(1260, 270 + i * 88 + (1 - k) * 20, 550, 72, { r: 16 });
    icon('export', 1300, 306 + i * 88 + (1 - k) * 20, 40, COL.green);
    text(f, 1340, 300 + i * 88 + (1 - k) * 20, { size: 24, weight: 700 });
    text(d, 1340, 328 + i * 88 + (1 - k) * 20, { size: 20, color: COL.dim });
    ctx.restore();
  });
  note(t, 8.0, 'HOW', 'On the Traits screen, Share results (ZIP) sends the models, segments, meshes and trait tables to email, Drive or a PC. With the development build and USB, tools/pull_model.sh copies them into data/results/<scan>/, and traits_check.py re-measures the segments on the PC as an independent check.', 110, 740, 1700, { size: 26, fill: 'rgba(123,228,149,0.08)', stroke: 'rgba(123,228,149,0.35)', color: COL.green });
});

// ---------------------------------------------------------------------------------------- 14 tips + outro
tut('t14_outro', (t, dur) => {
  const cam = new Cam(D.plantCenter, 100 + t * 8, 18, 0.6, 36, 520, 0);
  drawSplats(D.crop, cam, { mod: (i, s) => D.labels[i] !== 0 });
  blitGL(E.out(prog(t, 0.2, 1.2)) * 0.9, cam);
  const k1 = Math.min(1, 1 - E.inOut(prog(t, 6.6, 7.2)));
  if (k1 > 0) {
    ctx.save(); ctx.globalAlpha *= k1;
    heading(t, 'TIPS', 'For the best results');
    steps(t, [
      [0.8, 'Diffuse light, a still plant, and a ruler next to the pot.'],
      [1.8, 'Walk three slow loops: low, at 30°, and from above (60–110 s).'],
      [2.8, 'Put a plant\'s box bottom at the soil surface.'],
      [3.8, 'Use the same surface grid for everything you compare.'],
      [4.8, 'For plant volume, use the convex hull; check against hand measurements.'],
    ], 110, 300, 860, { size: 30 });
    ctx.restore();
  }
  const k2 = E.outExpo(prog(t, 7.2, 8.2));
  if (k2 > 0) {
    ctx.save(); ctx.globalAlpha *= k2;
    if (D.logo) ctx.drawImage(D.logo, 112, 104, 110, 110);
    text('SasyaMetric', 110, 330, { size: 110, weight: 800, display: true });
    text('3D plant phenotyping on the phone', 116, 392, { size: 32, weight: 500, color: COL.green });
    text('DEVELOPED BY', 116, 500, { size: 22, weight: 700, color: COL.faint, letter: 4 });
    text('Joe Johnson, PhD · Texas A&M University', 116, 552, { size: 42, weight: 700, display: true });
    text('joe4robotics@gmail.com', 116, 602, { size: 30, weight: 500, color: COL.green });
    text('PUBLICATION', 116, 700, { size: 22, weight: 700, color: COL.faint, letter: 4 });
    para('Johnson, J., Gyawali, P., & Bagavathiannan, M. (2026). Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology of shoot and root structures in complex mixed-species systems. Smart Agricultural Technology.',
      116, 742, 900, { size: 25, color: COL.dim, lh: 36 });
    text('sciencedirect.com/science/article/pii/S2772375526008932', 116, 900, { size: 24, color: COL.blue });
    ctx.restore();
  }
  fadeBlack(E.inOut(prog(t, dur - 0.6, dur)));
});

// ================================================================================================ phone chapters
const CROP_SHOTS = false; // true once the crop editor has been captured (steps 10-12)
const PH = { cx: 1585, cy: 560, h: 960 };           // phone position (right)
const MID = { x: 835, y: 235, w: 470, h: 705 };     // middle 3D window (portrait)
const midCam = (target, yaw, pitch, dist, fov = 36) => new Cam(target, yaw, pitch, dist, fov, MID.x + MID.w / 2 - W / 2, MID.y + MID.h / 2 - H / 2);

// ---------------------------------------------------------------------------------------- 3 home + about
tut('t03_home', (t, dur) => {
  heading(t, 'GETTING STARTED', 'Scans, Help and About');
  const r = phoneSeq(t, [[0, '01_home'], [9.0, '02_about'], [12.8, '03_about_more']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Install SasyaMetric and allow camera access. A notice on first start explains that your data stays on the phone.'],
    [3.0, 'Scans lists every capture. The ticks show how far each scan has got: Captured · 3DGS · Scaled · Segmented · Traits.'],
    [6.4, 'Tap ● New scan to start a new capture.'],
    [8.8, 'Help: this tutorial and a quick start. About: version, developer, publication, privacy policy and device status.'],
  ], 110, 310, 660);
  zoom(t, 3.4, 6.4, '01_home', r, 0.02, 0.152, 0.98, 0.292, 835, 470, 470);
  tap(t, 6.8, r, 0.817, 0.839); ring(r, 0.817, 0.839, t, 7.0, COL.amber, 46, 8.8);
  tap(t, 8.6, r, 0.833, 0.932); // About (Scans | Help | About)
  zoom(t, 9.8, 12.8, '02_about', r, 0.02, 0.152, 0.98, 0.575, 835, 330, 470, { label: 'Version · developer' });
  zoom(t, 13.4, dur, '03_about_more', r, 0.02, 0.135, 0.98, 0.37, 835, 420, 470, { label: 'Data and privacy' });
});

// ---------------------------------------------------------------------------------------- 4 capture setup
tut('t04_setup', (t, dur) => {
  heading(t, 'STEP 1 · CAPTURE', 'Set up the scene');
  const r = phoneSeq(t, [[0, '04_capture_ready']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Even, diffuse light: no direct sun or moving shadows.'],
    [2.8, 'Pot on a textured mat or paper, with a ruler next to it for the scale.'],
    [5.0, 'Keep the plant still: no wind, do not touch the leaves.'],
    [7.2, 'Tap New scan, aim at the pot and tap it to set the focus point (green circle).'],
    [11.0, 'Autofocus on, then press ● to start recording.'],
  ], 110, 310, 660);
  // example scene photo (this scan)
  const pk = Math.min(E.outExpo(prog(t, 2.8, 3.6)), 1 - E.inOut(prog(t, 7.0, 7.4)));
  if (pk > 0) { ctx.save(); ctx.globalAlpha *= pk; imgInto(D.photos[100], 835, 300, 470, 264, 'This scan: ruler next to the pot'); ctx.restore(); }
  tap(t, 7.6, r, 0.64, 0.49); ring(r, 0.64, 0.49, t, 7.9, COL.green, 40, 11.4);
  zoom(t, 8.4, 11.0, '04_capture_ready', r, 0.02, 0.08, 0.98, 0.2, 835, 330, 470, { label: 'Instructions on screen' });
  tap(t, 11.6, r, 0.85, 0.88); ring(r, 0.85, 0.88, t, 11.9, COL.red, 52, 15.5);
  zoom(t, 13.0, dur, '04_capture_ready', r, 0.0, 0.79, 0.7, 0.955, 835, 600, 470, { label: 'Coverage dial · autofocus' });
});

// ---------------------------------------------------------------------------------------- 5 capture: three loops
function elevationColor(i) {
  const x = D.cams[12 * i], y = D.cams[12 * i + 1], z = D.cams[12 * i + 2];
  const a = Math.atan2(y - 0.03, Math.hypot(x, z)) * 180 / Math.PI;
  return a < 20 ? COL.blue : a < 45 ? COL.green : COL.amber;
}
tut('t05_capture', (t, dur) => {
  heading(t, 'STEP 1 · CAPTURE', 'Walk three slow loops');
  const r = phoneSeq(t, [[0.6, '05_capture_walk']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Press ● and walk slowly around the plant.'],
    [3.4, 'Loop 1 low, from the side; loop 2 about 30° up; loop 3 from above.'],
    [7.4, 'Stay 30–60 cm away with the whole plant in view. 60–110 s is ideal; it stops at 120 s.'],
    [11.6, 'The dial fills in as you cover each angle; blurry frames are skipped.'],
    [15.6, 'Press ■ to finish. The scan is checked right away.'],
  ], 110, 310, 660);
  // the real camera path, coloured by height of view
  const cam = midCam([0, 0.3, 0], 20 + t * 9, 22, 3.9, 36);
  const n = 300, shown = Math.floor(n * E.inOut(prog(t, 3.4, 14.5)));
  const wk = E.outExpo(prog(t, 3.0, 3.8));
  if (wk > 0) {
    ctx.save(); ctx.globalAlpha *= wk;
    panel(MID.x, MID.y, MID.w, MID.h, { fill: 'rgba(0,0,0,0.35)' });
    ctx.save(); rrect(MID.x, MID.y, MID.w, MID.h, 22); ctx.clip();
    drawSplats(D.crop, cam, { mod: (i, s) => D.labels[i] !== 0 }); blitGL(1, cam);
    for (let i = 1; i < shown; i++) {
      const a = cam.project([D.cams[12 * (i - 1)], D.cams[12 * (i - 1) + 1], D.cams[12 * (i - 1) + 2]]), b = cam.project([D.cams[12 * i], D.cams[12 * i + 1], D.cams[12 * i + 2]]);
      if (!a || !b) continue;
      ctx.strokeStyle = elevationColor(i); ctx.lineWidth = 3.2; ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); ctx.stroke();
    }
    if (shown > 0) { const h = cam.project([D.cams[12 * (shown - 1)], D.cams[12 * (shown - 1) + 1], D.cams[12 * (shown - 1) + 2]]); if (h) { ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(h[0], h[1], 8, 0, Math.PI * 2); ctx.fill(); } }
    ctx.restore();
    [['low, side  < 20°', COL.blue], ['oblique  20–45°', COL.green], ['from above  > 45°', COL.amber]].forEach(([s, c], i) => {
      ctx.fillStyle = c; ctx.fillRect(MID.x + 24, MID.y + MID.h - 108 + i * 34, 26, 6);
      text(s, MID.x + 62, MID.y + MID.h - 99 + i * 34, { size: 21, color: COL.text });
    });
    text('Your scan: 300 keyframes in 115 s', MID.x + 24, MID.y + 44, { size: 22, weight: 600, color: COL.dim });
    ctx.restore();
  }
  zoom(t, 1.8, 7.2, '05_capture_walk', r, 0.0, 0.085, 1.0, 0.205, 110, 760, 640, { clipStart: 0.6, label: 'Live guide' });
  zoom(t, 11.8, 16.6, '05_capture_walk', r, 0.0, 0.79, 0.62, 0.95, 110, 780, 400, { clipStart: 0.6, label: 'Coverage dial' });
});

// ---------------------------------------------------------------------------------------- 7 train
tut('t07_train', (t, dur) => {
  heading(t, 'STEP 2 · TRAIN', 'Train the 3D model on the phone');
  const r = phoneSeq(t, [[0, '07_scan_detail'], [9.0, '08_train_card']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Open the scan. Quality checks confirm the capture: keyframes, points, coverage and pose consistency.'],
    [5.6, 'Scroll down to the 3D model card.'],
    [9.2, 'Pick a profile: Quick, Standard (recommended for measurements, ≈ 27 min) or High.'],
    [13.2, 'Tap Train 3D model. It runs in the background with a progress notification; the screen can be off.'],
    [17.4, 'When it is done, the model is cropped to a 500 mm cube around the focus point.'],
  ], 110, 310, 660);
  zoom(t, 1.6, 5.6, '07_scan_detail', r, 0.02, 0.445, 0.98, 0.655, 835, 380, 470, { label: 'Quality checks' });
  zoom(t, 6.0, 9.0, '07_scan_detail', r, 0.02, 0.665, 0.98, 0.975, 835, 330, 470, { label: '3D model card' });
  tap(t, 10.4, r, 0.37, 0.372); ring(r, 0.37, 0.372, t, 10.6, COL.green, 42, 13.2);
  zoom(t, 10.8, 13.2, '08_train_card', r, 0.02, 0.36, 0.98, 0.5, 835, 420, 470, { label: 'Profiles' });
  tap(t, 13.6, r, 0.26, 0.477);
  // a small "training" card in the middle
  const k = E.outExpo(prog(t, 14.2, 15.0));
  if (k > 0) {
    ctx.save(); ctx.globalAlpha *= k;
    panel(MID.x, 420, MID.w, 300, { fill: 'rgba(123,228,149,0.08)', stroke: 'rgba(123,228,149,0.35)' });
    const tr = E.inOut(prog(t, 14.4, 19.5));
    text('Training · Standard', MID.x + 30, 470, { size: 24, weight: 700, color: COL.green });
    ctx.fillStyle = 'rgba(255,255,255,0.12)'; rrect(MID.x + 30, 500, MID.w - 60, 14, 7); ctx.fill();
    ctx.fillStyle = COL.green; rrect(MID.x + 30, 500, (MID.w - 60) * tr, 14, 7); ctx.fill();
    text(`step ${Math.round(6000 * tr).toLocaleString('en-US')} / 6,000`, MID.x + 30, 560, { size: 30, weight: 800, display: true });
    text(`${Math.round(129762 * tr).toLocaleString('en-US')} Gaussians`, MID.x + 30, 604, { size: 24, color: COL.dim });
    text(`≈ ${Math.max(0, Math.round(26 * (1 - tr)))} min left`, MID.x + 30, 646, { size: 24, color: COL.dim });
    text('Pixel 9 · 26 min for this scan', MID.x + 30, 690, { size: 20, color: COL.faint });
    ctx.restore();
  }
});

// ---------------------------------------------------------------------------------------- 9 crop
tut('t09_crop', (t, dur) => {
  heading(t, 'AFTER TRAINING · CROP', 'Keep the plant, drop the room');
  const r = CROP_SHOTS ? phoneSeq(t, [[0, '07_scan_detail'], [6.0, '10_crop_editor'], [10.0, '12_crop_edit'], [16.0, '11_crop_enlarged']], PH.cx, PH.cy, PH.h)
    : phoneSeq(t, [[0, '07_scan_detail']], PH.cx, PH.cy, PH.h);
  if (!CROP_SHOTS) {
    zoom(t, 2.2, 9.6, '07_scan_detail', r, 0.0, 0.775, 1.0, 0.875, 110, 800, 560, { label: 'Crop box line · Edit crop box' });
    tap(t, 6.2, r, 0.23, 0.85);
  }
  steps(t, [
    [0.8, 'The trained model includes the room. The app keeps a 500 mm cube around the focus point.'],
    [5.8, 'Tap Edit crop box: move, resize and turn the box with the +/− buttons.'],
    [10.2, 'Top, side and isometric views show what stays. Arrows give the + direction: x′ red, y green, z′ blue.'],
    [15.0, 'Apply crop. Optional: Fit to object makes a tight box for you.'],
  ], 110, 310, 660);
  // 3D: full scene, the crop box, then everything outside fades
  const box = D.info.crop_box;
  const def = { center: [0, 0, 0], size: [0.5, 0.5, 0.5], yaw_deg: 0 };
  const cam = midCam([0, 0.0, 0], 30 + t * 6, 30, lerp(1.9, 1.1, E.inOut(prog(t, 10.5, 14.0))), 40);
  const bk = E.inOut(prog(t, 6.0, 8.0)), out = E.inOut(prog(t, 11.0, 13.0));
  const cur = { center: def.center.map((v, i) => lerp(v, box.center[i], bk)), size: def.size.map((v, i) => lerp(v, box.size[i], bk)), yaw_deg: lerp(0, box.yaw_deg, bk) };
  const r0 = cur.yaw_deg * Math.PI / 180, cs = Math.cos(r0), sn = Math.sin(r0);
  drawSplats(D.full, cam, {
    clip: [MID.x, MID.y, MID.w, MID.h],
    mod: (i, s) => {
      const dx = s[0] - cur.center[0], dz = s[2] - cur.center[2];
      const lx = cs * dx - sn * dz, lz = sn * dx + cs * dz;
      const inside = Math.abs(lx) <= cur.size[0] / 2 && Math.abs(s[1] - cur.center[1]) <= cur.size[1] / 2 && Math.abs(lz) <= cur.size[2] / 2;
      if (!inside) s[12] *= 1 - 0.97 * out;
      if (s[0] * s[0] + s[1] * s[1] + s[2] * s[2] > 1.0) s[12] = 0; // far room: would only block the view
    },
  });
  const wk = E.outExpo(prog(t, 0.6, 1.4));
  glWindow(MID.x, MID.y, MID.w, MID.h, cam, wk, bk < 1 ? '500 mm cube (default)' : 'Your crop box');
  ctx.save(); ctx.globalAlpha *= wk; rrect(MID.x, MID.y, MID.w, MID.h, 26); ctx.clip();
  box3(cam, cur, COL.yellow, 3, 1, E.inOut(prog(t, 1.4, 3.0)));
  ctx.restore();
});

// ---------------------------------------------------------------------------------------- 10 scale
tut('t10_scale', (t, dur) => {
  heading(t, 'STEP 3 · SCALE', 'Scale the model to real units');
  const r = phoneSeq(t, [[0.4, '14_viewer_orbit'], [9.0, '15_viewer_picks'], [16.0, '16_viewer_scaled']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Tap 3D viewer · scale. Drag to rotate, pinch to zoom, two fingers to pan, double-tap to reset.'],
    [8.8, 'Tap Pick points, then tap both ends of a known distance: the ruler, A then B.'],
    [15.6, 'Type the real distance (whole mm, 10–2000) and tap Add reference.'],
    [19.8, 'Tap Apply scale: the model is now in real units.'],
  ], 110, 310, 660);
  tap(t, 9.2, r, 0.12, 0.663);
  tap(t, 9.9, r, 0.237, 0.549); tap(t, 10.7, r, 0.643, 0.536);
  zoom(t, 11.4, 15.4, '13_viewer', r, 0.0, 0.33, 1.0, 0.47, 110, 760, 640, { label: 'Zoom in for precise picks' });
  tap(t, 18.8, r, 0.5, 0.766);
  zoom(t, 16.4, 19.6, '16_viewer_scaled', r, 0.0, 0.6, 1.0, 0.8, 110, 740, 560, { label: 'Distance and reference' });
  tap(t, 20.6, r, 0.5, 0.948);
  zoom(t, 21.0, dur, '16_viewer_scaled', r, 0.0, 0.835, 1.0, 0.975, 110, 860, 480, { label: 'Scale factor ×1.0023' });
  // middle: how a tap picks a surface point
  const R = D.info.ruler;
  const cam = midCam([R.a[0] * 0.5 + R.b[0] * 0.5, R.a[1] + 0.02, R.a[2] * 0.5 + R.b[2] * 0.5], 150, 42, 0.78, 40);
  drawSplats(D.crop, cam);
  const wk = E.outExpo(prog(t, 0.8, 1.6));
  glWindow(MID.x, MID.y, MID.w, MID.h, cam, wk, 'How a tap picks a point');
  ctx.save(); ctx.globalAlpha *= wk; rrect(MID.x, MID.y, MID.w, MID.h, 26); ctx.clip();
  const eye = [R.a[0] + 0.12, R.a[1] + 0.22, R.a[2] + 0.12], eyeB = [R.b[0] + 0.12, R.b[1] + 0.22, R.b[2] + 0.12];
  const ray = (from, to, k0, col) => {
    const k = E.inOut(prog(t, k0, k0 + 1.2)); if (k <= 0) return false;
    const end = [lerp(from[0], to[0], k), lerp(from[1], to[1], k), lerp(from[2], to[2], k)];
    line3(cam, from, end, col, 3);
    const e = cam.project(from); if (e) { ctx.fillStyle = col; ctx.beginPath(); ctx.arc(e[0], e[1], 9, 0, Math.PI * 2); ctx.fill(); }
    return k >= 1;
  };
  const hitA = ray(eye, R.a, 2.0, '#4DD0E1'), hitB = ray(eyeB, R.b, 10.0, '#F06292');
  const dot = (p, c, l) => { const q = cam.project(p); if (!q) return; ctx.beginPath(); ctx.arc(q[0], q[1], 12, 0, Math.PI * 2); ctx.fillStyle = c; ctx.fill(); ctx.strokeStyle = '#fff'; ctx.lineWidth = 3; ctx.stroke(); text(l, q[0], q[1] - 22, { size: 26, weight: 800, align: 'center' }); };
  if (hitA) dot(R.a, '#4DD0E1', 'A');
  if (hitB) { dot(R.b, '#F06292', 'B'); const lk = E.inOut(prog(t, 11.4, 12.2)); if (lk > 0) line3(cam, R.a, [lerp(R.a[0], R.b[0], lk), lerp(R.a[1], R.b[1], lk), lerp(R.a[2], R.b[2], lk)], COL.amber, 4); }
  ctx.restore();
  // explanation inside the window
  const ex = (at, until, lines) => {
    const k = Math.min(E.outExpo(prog(t, at, at + 0.6)), 1 - E.inOut(prog(t, until - 0.4, until))); if (k <= 0) return;
    ctx.save(); ctx.globalAlpha *= k * wk;
    panel(MID.x + 16, MID.y + MID.h - 190, MID.w - 32, 174, { fill: 'rgba(0,0,0,0.72)', stroke: 'rgba(255,255,255,0.15)', r: 16 });
    lines.forEach((l, i) => text(l[0], MID.x + 36, MID.y + MID.h - 146 + i * 38, { size: l[1] || 23, weight: l[2] || 500, color: l[3] || COL.text }));
    ctx.restore();
  };
  ex(3.2, 9.8, [['The tap sends a ray into the model.', 23, 600], ['The point is where the Gaussians along', 21, 400, COL.dim], ['the ray reach 50 % accumulated opacity:', 21, 400, COL.dim], ['the first visible surface.', 21, 400, COL.dim]]);
  ex(12.4, 19.8, [['A–B in the model: 146.66 mm', 23, 600], ['Real distance: 147 mm', 23, 600, COL.amber], ['scale = 147 / 146.66 = ×1.0023', 23, 700, COL.green]]);
  ex(20.4, dur, [['Every Gaussian is moved and resized:', 22, 600], ['p′ = 1.0023 × (p − focus point)', 23, 700, COL.green], ['ARCore is already close to metric;', 21, 400, COL.dim], ['the ruler makes it exact.', 21, 400, COL.dim]]);
});

// caption panel at the bottom of the middle window
function midCaption(t, at, until, lines, wk = 1) {
  const k = Math.min(E.outExpo(prog(t, at, at + 0.6)), 1 - E.inOut(prog(t, until - 0.4, until))); if (k <= 0) return;
  ctx.save(); ctx.globalAlpha *= k * wk;
  const h = 40 + lines.length * 34;
  panel(MID.x + 16, MID.y + MID.h - h - 16, MID.w - 32, h, { fill: 'rgba(0,0,0,0.72)', stroke: 'rgba(255,255,255,0.15)', r: 16 });
  lines.forEach((l, i) => text(l[0], MID.x + 36, MID.y + MID.h - h + 22 + i * 34, { size: l[1] || 22, weight: l[2] || 500, color: l[3] || COL.text }));
  ctx.restore();
}

// ---------------------------------------------------------------------------------------- 11 segment
tut('t11_segment', (t, dur) => {
  heading(t, 'STEP 4 · SEGMENT', 'Select each object in 3D');
  const r = phoneSeq(t, [[0, 's19a_seg_views'], [5.0, '18_seg_new'], [10.0, '19_seg_box'], [14.0, 's21a_seg_box_edit'], [20.5, '20_seg_lasso'], [23.5, '21_seg_lasso_draw']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Tap Segment (box · lasso). Each segment is listed with its colour and size.'],
    [5.0, 'New segment: pick a category or type a new one (Plant, Weed, Pot …), then Box or Lasso.'],
    [10.0, 'Box: move, resize and turn it with +/−. The views and photos show what is inside.'],
    [20.5, 'Lasso: tap Draw outline and trace around a part. Add, Remove or Keep inside.'],
    [26.5, 'Done saves each segment as its own file, in real units.'],
  ], 110, 310, 660, { last: 3 });
  // middle: segments in 3D
  const segs = D.info.segments;
  const cam = midCam(D.plantCenter.map((v, i) => i === 1 ? v - 0.03 : v), 30 + t * 5, 22, 1.02, 36);
  const L = { yaw: 10, pitch: 18, dist: 0.5 };
  const lcam = new Cam(D.plantCenter, L.yaw, L.pitch, L.dist, 36);
  const lassoK = E.inOut(prog(t, 21.5, 23.0)), coneK = E.inOut(prog(t, 23.2, 24.6));
  // the lasso outline (an ellipse around the plant as seen from lcam), in lcam pixels
  const pc = lcam.project(D.plantCenter), outline = [];
  for (let a = 0; a < Math.PI * 2; a += Math.PI / 18) outline.push([pc[0] + 260 * Math.cos(a) * (1 + 0.05 * Math.sin(3 * a)), pc[1] + 230 * Math.sin(a)]);
  const insideLasso = p => { const q = lcam.project(p); if (!q) return false; const dx = (q[0] - pc[0]) / 260, dy = (q[1] - pc[1]) / 230; return dx * dx + dy * dy < 1; };
  const gp = hex(COL.plant), gpot = hex(COL.pot);
  drawSplats(D.crop, cam, {
    clip: [MID.x, MID.y, MID.w, MID.h],
    mod: (i, s) => {
      const l = D.labels[i];
      if (t > 20.5 && coneK > 0) { // lasso demo: what the outline selects, through the depth
        const inn = insideLasso([s[0], s[1], s[2]]);
        if (inn) { const c = [0.4, 0.85, 1.0]; s[9] = lerp(s[9], c[0], 0.6 * coneK); s[10] = lerp(s[10], c[1], 0.6 * coneK); s[11] = lerp(s[11], c[2], 0.6 * coneK); }
        else s[12] *= lerp(1, 0.3, coneK);
        return;
      }
      if (l === 0) { s[12] *= 0.35; return; }
      const c = l === 1 ? gp : gpot; const m = 0.5;
      s[9] = lerp(s[9], c[0], m); s[10] = lerp(s[10], c[1], m); s[11] = lerp(s[11], c[2], m);
    },
  });
  const wk = E.outExpo(prog(t, 0.6, 1.4));
  glWindow(MID.x, MID.y, MID.w, MID.h, cam, wk, 'In 3D');
  ctx.save(); ctx.globalAlpha *= wk; rrect(MID.x, MID.y, MID.w, MID.h, 26); ctx.clip();
  const bk = Math.min(E.inOut(prog(t, 10.5, 12.5)), 1 - E.inOut(prog(t, 20.0, 20.6)));
  if (bk > 0 && segs[0].box) box3(cam, segs[0].box, COL.yellow, 3, 1, bk);
  if (bk > 0 && segs[1].box) box3(cam, segs[1].box, COL.yellow, 2, 0.7, bk);
  if (t > 20.5) {
    // lasso camera, its outline and the cone through the depth
    const e = lcam.eye(), v = lcam.view(), f = lcam.focal(H);
    const dirOf = ([px, py]) => { const cx = (px - W / 2) / f, cy = -(py - H / 2) / f; return [cx * v[0] + cy * v[4] - v[8], cx * v[1] + cy * v[5] - v[9], cx * v[2] + cy * v[6] - v[10]]; };
    const n = Math.floor(outline.length * lassoK);
    for (let i = 0; i < n; i++) {
      const d = dirOf(outline[i]), d2 = dirOf(outline[(i + 1) % outline.length]);
      const near = 0.18, far = near + 0.75 * coneK;
      const a = [e[0] + d[0] * near, e[1] + d[1] * near, e[2] + d[2] * near], b = [e[0] + d2[0] * near, e[1] + d2[1] * near, e[2] + d2[2] * near];
      if (i < n - 1 || lassoK >= 1) line3(cam, a, b, '#4FC3F7', 3);
      if (coneK > 0 && i % 2 === 0) line3(cam, a, [e[0] + d[0] * far, e[1] + d[1] * far, e[2] + d[2] * far], 'rgba(79,195,247,0.55)', 1.5);
    }
    const ep = cam.project(e); if (ep) { ctx.fillStyle = '#4FC3F7'; ctx.beginPath(); ctx.arc(ep[0], ep[1], 8, 0, Math.PI * 2); ctx.fill(); }
  }
  ctx.restore();
  midCaption(t, 1.6, 10.0, [['Segments in their colours:', 22, 600], ['plant (green), pot (red); the rest', 21, 400, COL.dim], ['stays unassigned.', 21, 400, COL.dim]], wk);
  midCaption(t, 12.6, 20.4, [['Box: everything inside belongs', 22, 600], ['to the segment. Put a plant\'s box', 21, 400, COL.dim], ['bottom at the soil surface.', 21, 400, COL.dim]], wk);
  midCaption(t, 24.6, dur, [['A lasso outline selects through', 22, 600], ['the whole depth of the view (only', 21, 400, COL.dim], ['inside the box, if there is one).', 21, 400, COL.dim], ['The newest segment wins.', 21, 600, COL.green]], wk);
  // magnified UI over the middle window
  zoom(t, 1.8, 4.8, 's19a_seg_views', r, 0.0, 0.34, 1.0, 0.53, 835, 300, 470, { label: 'Segment list' });
  zoom(t, 5.6, 9.8, '18_seg_new', r, 0.12, 0.27, 0.88, 0.70, 835, 290, 470, { label: 'Category + Box / Lasso' });
  zoom(t, 10.6, 13.8, '19_seg_box', r, 0.0, 0.2, 1.0, 0.36, 835, 700, 470, { label: 'Top · side · isometric' });
  zoom(t, 21.0, 23.4, '20_seg_lasso', r, 0.0, 0.69, 1.0, 0.92, 835, 640, 470, { label: 'Outline modes' });
});

// ---------------------------------------------------------------------------------------- 12 traits
tut('t12_traits', (t, dur) => {
  heading(t, 'STEP 5 · TRAITS', 'Measure every segment');
  const r = phoneSeq(t, [[0, '25_scan_done'], [4.0, '22_traits_top'], [12.0, '23_traits_card'], [20.0, '24_traits_scroll']], PH.cx, PH.cy, PH.h);
  steps(t, [
    [0.8, 'Tap Traits (height · volume · area). Each segment is measured on the phone in about a second.'],
    [4.2, 'By category: the mean height and the total of each trait per category.'],
    [12.0, 'Each segment: height, volume, surface area, convex hull volume and area, one-sided leaf area.'],
    [17.2, 'Choose the surface grid (1, 1.5 or 2 mm) and keep it the same for everything you compare.'],
    [22.4, 'Saved with the model: traits.csv, traits_by_category.csv, traits.json and a surface mesh per segment.'],
  ], 110, 310, 660, { last: 3 });
  tap(t, 1.6, r, 0.33, 0.322);
  tap(t, 17.8, r, 0.30, 0.862);
  // middle: how the traits are measured
  const m = D.plantMesh, plant = D.info.traits.segments[0];
  const cam = midCam(D.plantCenter, 200 + t * 6, 18, 0.62, 36);
  const wk = E.outExpo(prog(t, 0.6, 1.4));
  const meshK = prog(t, 7.0, 9.0);
  if (meshK < 1) drawSplats(D.crop, cam, { clip: [MID.x, MID.y, MID.w, MID.h], mod: (i, s) => { if (D.labels[i] !== 1) return false; s[12] *= 1 - meshK; } });
  else gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  if (meshK > 0) drawMesh(m, cam, { color: [0.36, 0.78, 0.48], clipY: lerp(m.lo[1] - 0.005, m.hi[1] + 0.005, E.inOut(meshK)), clear: meshK >= 1 });
  glWindow(MID.x, MID.y, MID.w, MID.h, cam, wk, 'How it is measured');
  ctx.save(); ctx.globalAlpha *= wk; rrect(MID.x, MID.y, MID.w, MID.h, 26); ctx.clip();
  const hk = Math.min(E.inOut(prog(t, 15.5, 16.5)), 1 - E.inOut(prog(t, 22.0, 22.6)));
  if (hk > 0) {
    ctx.strokeStyle = `rgba(108,184,255,${0.55 * hk})`; ctx.lineWidth = 1.3; ctx.beginPath();
    const h = D.hull;
    for (let i = 0; i < h.length; i += 6) { const p = cam.project([h[i], h[i + 1], h[i + 2]]), q = cam.project([h[i + 3], h[i + 4], h[i + 5]]); if (p && q) { ctx.moveTo(p[0], p[1]); ctx.lineTo(q[0], q[1]); } }
    ctx.stroke();
    const top = cam.project([D.plantCenter[0], m.hi[1], D.plantCenter[2]]), bot = cam.project([D.plantCenter[0], m.lo[1], D.plantCenter[2]]);
    if (top && bot) {
      const x = MID.x + MID.w - 60; ctx.globalAlpha *= hk;
      ctx.strokeStyle = COL.amber; ctx.lineWidth = 3; ctx.beginPath(); ctx.moveTo(x, bot[1]); ctx.lineTo(x, top[1]); ctx.moveTo(x - 12, bot[1]); ctx.lineTo(x + 12, bot[1]); ctx.moveTo(x - 12, top[1]); ctx.lineTo(x + 12, top[1]); ctx.stroke();
      text(`${plant.height_cm.toFixed(1)} cm`, x - 16, (top[1] + bot[1]) / 2, { size: 26, weight: 800, color: COL.amber, align: 'right' });
    }
  }
  ctx.restore();
  midCaption(t, 1.6, 7.0, [['The segment\'s Gaussians …', 22, 600], ['(here test_plant 1: 5,646)', 21, 400, COL.dim]], wk);
  midCaption(t, 7.2, 15.2, [['… become a closed surface where', 22, 600], ['they cover 50 % (1.5 mm grid).', 21, 400, COL.dim], [`Volume ${plant.volume_cm3.toFixed(1)} cm³ · area ${plant.surface_area_cm2.toFixed(1)} cm²`, 21, 600, COL.green]], wk);
  midCaption(t, 15.6, 22.4, [['Height along gravity; convex hull', 22, 600], ['= canopy volume and area.', 21, 400, COL.dim], [`Hull ${plant.hull_volume_cm3.toFixed(1)} cm³ · ${plant.hull_area_cm2.toFixed(1)} cm²`, 21, 600, COL.blue]], wk);
  midCaption(t, 22.6, dur, [['Thin leaves are wrapped on both', 22, 600], ['sides: one-sided leaf area', 21, 400, COL.dim], [`= ½ surface area = ${plant.leaf_area_one_side_cm2.toFixed(1)} cm²`, 21, 600, COL.green]], wk);
  zoom(t, 4.8, 11.8, '22_traits_top', r, 0.0, 0.175, 1.0, 0.49, 835, 260, 470, { label: 'By category' });
  zoom(t, 12.6, 17.0, '23_traits_card', r, 0.0, 0.19, 1.0, 0.487, 835, 260, 470, { label: 'Each segment' });
  zoom(t, 18.0, 21.8, '23_traits_card', r, 0.0, 0.80, 1.0, 0.95, 835, 330, 470, { label: 'Surface grid' });
});
