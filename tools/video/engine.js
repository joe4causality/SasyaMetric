// SasyaMetric video engine: deterministic frame rendering on a 1920x1080 canvas (2D) with a WebGL2 layer for
// Gaussian splats and meshes. renderFrame(scene, t) draws one frame; the driver grabs it as JPEG.
'use strict';
const W = 1920, H = 1080, FPS = 30;
const main = document.getElementById('main');
const ctx = main.getContext('2d');
const glc = document.createElement('canvas'); glc.width = W; glc.height = H;
const gl = glc.getContext('webgl2', { premultipliedAlpha: true, alpha: true, preserveDrawingBuffer: true, antialias: true });

const FOOTNOTE = 'J.Johnson, M. Bagavathiannan, Texas A&M University';
const COL = {
  bg0: '#07100c', bg1: '#0d1f18', text: '#F2F7F3', dim: 'rgba(242,247,243,0.66)', faint: 'rgba(242,247,243,0.38)',
  green: '#7BE495', leaf: '#4CC27A', mint: '#B8F5C9', amber: '#FFC86B', red: '#EF6B5E', blue: '#6CB8FF', violet: '#B79CFF',
  plant: '#66BB6A', pot: '#EF5350', yellow: '#FFD54F',
};

// ------------------------------------------------------------------------------------------------ maths
const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x));
const lerp = (a, b, t) => a + (b - a) * t;
const prog = (t, a, b) => clamp((t - a) / (b - a));
const E = {
  lin: x => x,
  inOut: x => x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2,
  out: x => 1 - Math.pow(1 - x, 3),
  outExpo: x => x >= 1 ? 1 : 1 - Math.pow(2, -10 * x),
  inExpo: x => x <= 0 ? 0 : Math.pow(2, 10 * x - 10),
  outBack: x => { const c1 = 1.70158, c3 = c1 + 1; return 1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2); },
  inOutSine: x => -(Math.cos(Math.PI * x) - 1) / 2,
};
// in/out envelope: 0 before a, rises over `fi`, 1, falls over `fo` before b
const env = (t, a, b, fi = 0.5, fo = 0.5) => Math.min(E.out(prog(t, a, a + fi)), 1 - E.inOut(prog(t, b - fo, b)));
function rng(seed) { let s = seed >>> 0 || 1; return () => ((s = (s * 1664525 + 1013904223) >>> 0) / 4294967296); }

// ------------------------------------------------------------------------------------------------ 2D helpers
function fontOf(o) {
  const fam = o.display ? 'InterDisplay' : 'Inter';
  return `${o.weight || 400} ${o.size || 32}px ${fam}`;
}
function text(str, x, y, o = {}) {
  ctx.save();
  ctx.globalAlpha *= (o.alpha ?? 1);
  ctx.font = fontOf(o);
  ctx.fillStyle = o.color || COL.text;
  ctx.textAlign = o.align || 'left';
  ctx.textBaseline = o.baseline || 'alphabetic';
  if (o.letter) ctx.letterSpacing = o.letter + 'px';
  if (o.shadow) { ctx.shadowColor = 'rgba(0,0,0,0.55)'; ctx.shadowBlur = o.shadow; }
  ctx.fillText(str, x, y);
  ctx.restore();
}
function measure(str, o) { ctx.save(); ctx.font = fontOf(o); if (o.letter) ctx.letterSpacing = o.letter + 'px'; const w = ctx.measureText(str).width; ctx.restore(); return w; }
// words rise in one after another, masked
function rise(str, x, y, t, t0, o = {}) {
  const words = str.split(' ');
  const per = o.per ?? 0.06, dur = o.dur ?? 0.7, size = o.size || 32;
  let cx = x;
  if (o.align === 'center') cx = x - measure(str, o) / 2;
  if (o.align === 'right') cx = x - measure(str, o);
  const sp = measure(' ', o);
  words.forEach((w, i) => {
    const k = E.outExpo(prog(t, t0 + i * per, t0 + i * per + dur));
    const ww = measure(w, o);
    ctx.save();
    ctx.beginPath(); ctx.rect(cx - 4, y - size * 1.1, ww + 8, size * 1.45); ctx.clip();
    text(w, cx, y + (1 - k) * size * 1.1, { ...o, align: 'left', alpha: (o.alpha ?? 1) * k });
    ctx.restore();
    cx += ww + sp;
  });
}
// wrapped paragraph; returns height used
function para(str, x, y, maxW, o = {}) {
  const lh = o.lh || (o.size || 30) * 1.42;
  const lines = [];
  for (const raw of str.split('\n')) {
    let line = '';
    for (const w of raw.split(' ')) {
      const test = line ? line + ' ' + w : w;
      if (measure(test, o) > maxW && line) { lines.push(line); line = w; } else line = test;
    }
    lines.push(line);
  }
  const t = o.t, t0 = o.t0 ?? 0;
  lines.forEach((l, i) => {
    if (t === undefined) text(l, x, y + i * lh, o);
    else {
      const k = E.outExpo(prog(t, t0 + i * (o.per ?? 0.12), t0 + i * (o.per ?? 0.12) + 0.8));
      text(l, x + (1 - k) * 24, y + i * lh, { ...o, alpha: (o.alpha ?? 1) * k });
    }
  });
  return lines.length * lh;
}
function rrect(x, y, w, h, r) {
  ctx.beginPath(); ctx.moveTo(x + r, y); ctx.arcTo(x + w, y, x + w, y + h, r); ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r); ctx.arcTo(x, y, x + w, y, r); ctx.closePath();
}
function panel(x, y, w, h, o = {}) {
  ctx.save();
  ctx.globalAlpha *= (o.alpha ?? 1);
  rrect(x, y, w, h, o.r ?? 22);
  ctx.fillStyle = o.fill || 'rgba(255,255,255,0.06)'; ctx.fill();
  ctx.lineWidth = 1.5; ctx.strokeStyle = o.stroke || 'rgba(255,255,255,0.12)'; ctx.stroke();
  ctx.restore();
}
function chip(str, x, y, o = {}) {
  const size = o.size || 24, padX = size * 0.75, h = size * 1.75;
  const w = measure(str, { size, weight: o.weight || 600 }) + padX * 2;
  ctx.save(); ctx.globalAlpha *= (o.alpha ?? 1);
  rrect(x, y, w, h, h / 2); ctx.fillStyle = o.fill || 'rgba(123,228,149,0.16)'; ctx.fill();
  ctx.strokeStyle = o.stroke || 'rgba(123,228,149,0.55)'; ctx.lineWidth = 1.5; ctx.stroke();
  text(str, x + padX, y + h * 0.66, { size, weight: o.weight || 600, color: o.color || COL.green });
  ctx.restore();
  return w;
}
function background(t, o = {}) {
  const g = ctx.createLinearGradient(0, 0, W, H);
  g.addColorStop(0, o.c0 || COL.bg0); g.addColorStop(1, o.c1 || COL.bg1);
  ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
  // slow drifting glows
  const glow = (x, y, r, c) => { const rg = ctx.createRadialGradient(x, y, 0, x, y, r); rg.addColorStop(0, c); rg.addColorStop(1, 'rgba(0,0,0,0)'); ctx.fillStyle = rg; ctx.fillRect(0, 0, W, H); };
  glow(W * (0.72 + 0.05 * Math.sin(t * 0.21)), H * (0.38 + 0.06 * Math.cos(t * 0.17)), 900, o.glow1 || 'rgba(76,194,122,0.16)');
  glow(W * (0.18 + 0.04 * Math.cos(t * 0.13)), H * (0.85 + 0.04 * Math.sin(t * 0.19)), 800, o.glow2 || 'rgba(108,184,255,0.07)');
  // fine grid
  if (o.grid !== false) {
    ctx.save(); ctx.globalAlpha = 0.05; ctx.strokeStyle = '#ffffff'; ctx.lineWidth = 1;
    const off = (t * 6) % 80;
    for (let x = -80 + off; x < W; x += 80) { ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, H); ctx.stroke(); }
    for (let y = -80 + off; y < H; y += 80) { ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(W, y); ctx.stroke(); }
    ctx.restore();
  }
}
function vignette() {
  const rg = ctx.createRadialGradient(W / 2, H / 2, H * 0.45, W / 2, H / 2, H * 1.05);
  rg.addColorStop(0, 'rgba(0,0,0,0)'); rg.addColorStop(1, 'rgba(0,0,0,0.55)');
  ctx.fillStyle = rg; ctx.fillRect(0, 0, W, H);
}
function footnote() {
  text(FOOTNOTE, 36, H - 30, { size: 20, weight: 500, color: 'rgba(242,247,243,0.62)' });
}
function fadeBlack(a) { if (a > 0) { ctx.fillStyle = `rgba(0,0,0,${a})`; ctx.fillRect(0, 0, W, H); } }
function arrow(x0, y0, x1, y1, color, w = 4, head = 16) {
  ctx.save(); ctx.strokeStyle = color; ctx.fillStyle = color; ctx.lineWidth = w; ctx.lineCap = 'round';
  ctx.beginPath(); ctx.moveTo(x0, y0); ctx.lineTo(x1, y1); ctx.stroke();
  const a = Math.atan2(y1 - y0, x1 - x0);
  ctx.beginPath(); ctx.moveTo(x1, y1); ctx.lineTo(x1 - head * Math.cos(a - 0.45), y1 - head * Math.sin(a - 0.45));
  ctx.lineTo(x1 - head * Math.cos(a + 0.45), y1 - head * Math.sin(a + 0.45)); ctx.closePath(); ctx.fill();
  ctx.restore();
}
// phone with a screenshot (image or canvas); cx, cy centre, h = outer height; returns screen rect
function phone(img, cx, cy, h, o = {}) {
  const ratio = 1080 / 2424, sh = h * 0.965, sw = sh * ratio, bw = sw + h * 0.035, bh = h;
  const x = cx - bw / 2, y = cy - bh / 2;
  ctx.save();
  ctx.globalAlpha *= (o.alpha ?? 1);
  ctx.translate(cx, cy); ctx.rotate(o.rot || 0); ctx.scale(o.scale || 1, o.scale || 1); ctx.translate(-cx, -cy);
  ctx.shadowColor = 'rgba(0,0,0,0.6)'; ctx.shadowBlur = 60; ctx.shadowOffsetY = 24;
  rrect(x, y, bw, bh, bw * 0.13); ctx.fillStyle = '#1b1f1d'; ctx.fill();
  ctx.shadowColor = 'transparent';
  ctx.lineWidth = 3; ctx.strokeStyle = 'rgba(255,255,255,0.16)'; ctx.stroke();
  const sx = cx - sw / 2, sy = cy - sh / 2;
  ctx.save(); rrect(sx, sy, sw, sh, sw * 0.105); ctx.clip();
  if (img) ctx.drawImage(img, sx, sy, sw, sh); else { ctx.fillStyle = '#0e1411'; ctx.fillRect(sx, sy, sw, sh); }
  if (o.overlay) o.overlay(sx, sy, sw, sh);
  ctx.restore();
  ctx.restore();
  return { x: sx, y: sy, w: sw, h: sh };
}
// highlight ring on the phone screen; (u, v) = position as a fraction of the screenshot
function ring(rect, u, v, t, t0, color = COL.amber, r = 46, until = 1e9) {
  const k = Math.min(prog(t, t0, t0 + 0.6), 1 - prog(t, until - 0.3, until));
  if (k <= 0) return;
  const x = rect.x + u * rect.w, y = rect.y + v * rect.h;
  ctx.save();
  const pulse = 1 + 0.08 * Math.sin((t - t0) * 6);
  ctx.globalAlpha = E.out(k);
  ctx.lineWidth = 5; ctx.strokeStyle = color;
  ctx.beginPath(); ctx.arc(x, y, r * E.outBack(k) * pulse, 0, Math.PI * 2); ctx.stroke();
  ctx.globalAlpha = 0.18 * E.out(k); ctx.fillStyle = color; ctx.fill();
  ctx.restore();
  return { x, y };
}

// ------------------------------------------------------------------------------------------------ camera
class Cam {
  constructor(target = [0, 0, 0], yaw = 0, pitch = 20, dist = 0.5, fov = 40, ox = 0, oy = 0) { Object.assign(this, { target, yaw, pitch, dist, fov, ox, oy }); }
  eye() {
    const y = this.yaw * Math.PI / 180, p = this.pitch * Math.PI / 180, t = this.target;
    return [t[0] + this.dist * Math.cos(p) * Math.sin(y), t[1] + this.dist * Math.sin(p), t[2] + this.dist * Math.cos(p) * Math.cos(y)];
  }
  // row-major world -> camera (camera looks down -Z)
  view() {
    const e = this.eye(), t = this.target;
    let f = [t[0] - e[0], t[1] - e[1], t[2] - e[2]]; const fl = Math.hypot(...f); f = f.map(v => v / fl);
    let r = [f[1] * 0 - f[2] * 1, f[2] * 0 - f[0] * 0, f[0] * 1 - f[1] * 0]; // f x up(0,1,0)
    const rl = Math.hypot(...r) || 1; r = r.map(v => v / rl);
    const u = [r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0]];
    return [r[0], r[1], r[2], -(r[0] * e[0] + r[1] * e[1] + r[2] * e[2]),
            u[0], u[1], u[2], -(u[0] * e[0] + u[1] * e[1] + u[2] * e[2]),
            -f[0], -f[1], -f[2], (f[0] * e[0] + f[1] * e[1] + f[2] * e[2]),
            0, 0, 0, 1];
  }
  focal(h) { return (h / 2) / Math.tan(this.fov * Math.PI / 360); }
  // world -> [px, py, depth] on a w x h viewport at (ox, oy); null if behind
  project(p, w = W, h = H, ox = this.ox, oy = this.oy, v = this.view()) {
    const x = v[0] * p[0] + v[1] * p[1] + v[2] * p[2] + v[3], y = v[4] * p[0] + v[5] * p[1] + v[6] * p[2] + v[7], z = v[8] * p[0] + v[9] * p[1] + v[10] * p[2] + v[11];
    if (z > -1e-3) return null;
    const f = this.focal(h);
    return [ox + w / 2 + f * x / -z, oy + h / 2 - f * y / -z, -z];
  }
}
const colMajor = v => [v[0], v[4], v[8], v[12], v[1], v[5], v[9], v[13], v[2], v[6], v[10], v[14], v[3], v[7], v[11], v[15]];
function perspective(fovDeg, aspect, near = 0.005, far = 50) {
  const f = 1 / Math.tan(fovDeg * Math.PI / 360);
  return [f / aspect, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) / (near - far), -1, 0, 0, 2 * far * near / (near - far), 0];
}

// ------------------------------------------------------------------------------------------------ WebGL: splats
function shader(type, src) { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); return s; }
function program(vs, fs) { const p = gl.createProgram(); gl.attachShader(p, shader(gl.VERTEX_SHADER, vs)); gl.attachShader(p, shader(gl.FRAGMENT_SHADER, fs)); gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); return p; }

const SPLAT_VS = `#version 300 es
precision highp float; precision highp int; precision highp sampler2D;
uniform sampler2D uData; uniform mat4 uView; uniform mat4 uProj; uniform vec2 uFocal; uniform vec2 uViewport; uniform int uTexWidth;
layout(location = 0) in vec2 aCorner; layout(location = 1) in uint aIndex;
out vec4 vColor; out vec2 vPos;
vec4 texel(int k) { return texelFetch(uData, ivec2(k % uTexWidth, k / uTexWidth), 0); }
void main() {
  int base = int(aIndex) * 4;
  vec4 t0 = texel(base); vec4 t1 = texel(base + 1); vec4 t2 = texel(base + 2); vec4 t3 = texel(base + 3);
  vec4 cam = uView * vec4(t0.xyz, 1.0); vec4 clip = uProj * cam; float lim = 1.3 * clip.w;
  if (cam.z > -0.005 || clip.x < -lim || clip.x > lim || clip.y < -lim || clip.y > lim || t0.w < 0.004) { gl_Position = vec4(0.0, 0.0, 2.0, 1.0); return; }
  float z = -cam.z;
  mat3 sigma = mat3(t1.x, t1.y, t1.z, t1.y, t1.w, t2.x, t1.z, t2.x, t2.y);
  mat3 w = mat3(uView);
  mat3 j = mat3(uFocal.x / z, 0.0, 0.0, 0.0, uFocal.y / z, 0.0, uFocal.x * cam.x / (z * z), uFocal.y * cam.y / (z * z), 0.0);
  mat3 a = j * w; mat3 c = a * sigma * transpose(a);
  float cxx = c[0][0] + 0.3; float cxy = c[0][1]; float cyy = c[1][1] + 0.3;
  float mid = 0.5 * (cxx + cyy); float rad = length(vec2(0.5 * (cxx - cyy), cxy));
  float l1 = mid + rad; float l2 = mid - rad;
  if (l2 <= 0.0) { gl_Position = vec4(0.0, 0.0, 2.0, 1.0); return; }
  vec2 v1 = vec2(cxy, l1 - cxx); float n1 = length(v1);
  v1 = n1 > 1e-12 ? v1 / n1 : (cxx >= cyy ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
  vec2 major = min(sqrt(2.0 * l1), 2048.0) * v1; vec2 minor = min(sqrt(2.0 * l2), 2048.0) * vec2(-v1.y, v1.x);
  vec2 offsetPx = aCorner.x * major + aCorner.y * minor;
  gl_Position = vec4(clip.xy / clip.w + offsetPx * 2.0 / uViewport, 0.0, 1.0);
  vPos = aCorner; vColor = vec4(t2.z, t2.w, t3.x, t0.w);
}`;
const SPLAT_FS = `#version 300 es
precision highp float; in vec4 vColor; in vec2 vPos; out vec4 fragColor;
void main() { float r2 = dot(vPos, vPos); if (r2 > 4.0) discard; float alpha = min(0.99, vColor.a * exp(-r2)); if (alpha < 1.0 / 255.0) discard; fragColor = vec4(vColor.rgb * alpha, alpha); }`;

const TEXW = 1024;
let splatProg, splatVao, splatTex, cornerBuf, indexBuf;
function initGL() {
  splatProg = program(SPLAT_VS, SPLAT_FS);
  splatVao = gl.createVertexArray(); gl.bindVertexArray(splatVao);
  cornerBuf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, cornerBuf);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-2, -2, 2, -2, -2, 2, 2, 2]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
  indexBuf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, indexBuf);
  gl.enableVertexAttribArray(1); gl.vertexAttribIPointer(1, 1, gl.UNSIGNED_INT, 0, 0); gl.vertexAttribDivisor(1, 1);
  gl.bindVertexArray(null);
  splatTex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, splatTex);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
  initMesh();
}
// model: Float32Array n x 13 (x y z, c00 c01 c02 c11 c12 c22, r g b, a)
function splatModel(buf) { const a = new Float32Array(buf); return { n: a.length / 13, d: a }; }
let packBuf = null;
// draw splats into the GL canvas; o.mod(i, out13) may change a splat (out13 prefilled); o.clear (default true)
function drawSplats(model, cam, o = {}) {
  const n = model.n, d = model.d, rows = Math.ceil(n * 4 / TEXW);
  if (!packBuf || packBuf.length < rows * TEXW * 4) packBuf = new Float32Array(rows * TEXW * 4);
  const pk = packBuf, tmp = new Float32Array(13);
  const v = cam.view();
  const depth = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    let s = d.subarray(13 * i, 13 * i + 13);
    if (o.mod) { tmp.set(s); if (o.mod(i, tmp) === false) tmp[12] = 0; s = tmp; }
    const b = 16 * i;
    pk[b] = s[0]; pk[b + 1] = s[1]; pk[b + 2] = s[2]; pk[b + 3] = s[12];
    pk[b + 4] = s[3]; pk[b + 5] = s[4]; pk[b + 6] = s[5]; pk[b + 7] = s[6];
    pk[b + 8] = s[7]; pk[b + 9] = s[8]; pk[b + 10] = s[9]; pk[b + 11] = s[10];
    pk[b + 12] = s[11]; pk[b + 13] = 0; pk[b + 14] = 0; pk[b + 15] = 0;
    depth[i] = v[8] * s[0] + v[9] * s[1] + v[10] * s[2] + v[11]; // more negative = farther
  }
  // back to front (ascending camera z): 16-bit counting sort
  let dmin = Infinity, dmax = -Infinity;
  for (let i = 0; i < n; i++) { const z = depth[i]; if (z < dmin) dmin = z; if (z > dmax) dmax = z; }
  const B = 65536, cnt = new Uint32Array(B + 1), key = new Uint16Array(n), sc = (B - 1) / Math.max(1e-9, dmax - dmin);
  for (let i = 0; i < n; i++) { const k = ((depth[i] - dmin) * sc) | 0; key[i] = k; cnt[k + 1]++; }
  for (let k = 0; k < B; k++) cnt[k + 1] += cnt[k];
  const order = new Uint32Array(n);
  for (let i = 0; i < n; i++) order[cnt[key[i]]++] = i;
  gl.viewport(0, 0, W, H); gl.disable(gl.SCISSOR_TEST);
  if (o.clear !== false) { gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); }
  gl.useProgram(splatProg);
  gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, splatTex);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA32F, TEXW, rows, 0, gl.RGBA, gl.FLOAT, pk.subarray(0, rows * TEXW * 4));
  gl.bindVertexArray(splatVao);
  gl.bindBuffer(gl.ARRAY_BUFFER, indexBuf); gl.bufferData(gl.ARRAY_BUFFER, order, gl.DYNAMIC_DRAW);
  const vw = o.w || W, vh = o.h || H;
  gl.viewport(o.x || 0, H - (o.y || 0) - vh, vw, vh);
  // o.clip = [x, y, w, h] on the main canvas: only that part is shaded (the GL layer is blitted shifted by cam.ox / oy)
  if (o.clip) { const [cx, cy, cw, ch] = o.clip; gl.enable(gl.SCISSOR_TEST); gl.scissor(Math.floor(cx - cam.ox), Math.floor(H - (cy - cam.oy) - ch), Math.ceil(cw), Math.ceil(ch)); }
  else gl.disable(gl.SCISSOR_TEST);
  gl.uniform1i(gl.getUniformLocation(splatProg, 'uData'), 0);
  gl.uniformMatrix4fv(gl.getUniformLocation(splatProg, 'uView'), false, colMajor(v));
  gl.uniformMatrix4fv(gl.getUniformLocation(splatProg, 'uProj'), false, perspective(cam.fov, vw / vh));
  const f = cam.focal(vh);
  gl.uniform2f(gl.getUniformLocation(splatProg, 'uFocal'), f, f);
  gl.uniform2f(gl.getUniformLocation(splatProg, 'uViewport'), vw, vh);
  gl.uniform1i(gl.getUniformLocation(splatProg, 'uTexWidth'), TEXW);
  gl.disable(gl.DEPTH_TEST); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
  gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, n);
  gl.bindVertexArray(null); gl.disable(gl.SCISSOR_TEST);
}

// ------------------------------------------------------------------------------------------------ WebGL: meshes
const MESH_VS = `#version 300 es
precision highp float;
uniform mat4 uView; uniform mat4 uProj;
layout(location = 0) in vec3 aPos; layout(location = 1) in vec3 aNrm;
out vec3 vN; out vec3 vV; out float vY;
void main() { vec4 c = uView * vec4(aPos, 1.0); gl_Position = uProj * c; vN = mat3(uView) * aNrm; vV = -c.xyz; vY = aPos.y; }`;
const MESH_FS = `#version 300 es
precision highp float;
uniform vec3 uColor; uniform float uAlpha; uniform vec2 uClipY; uniform vec3 uCut;
in vec3 vN; in vec3 vV; in float vY; out vec4 fragColor;
void main() {
  if (vY > uClipY.y) discard;
  vec3 n = normalize(vN); vec3 v = normalize(vV);
  if (dot(n, v) < 0.0) n = -n;
  vec3 l1 = normalize(vec3(0.4, 0.8, 0.6)); vec3 l2 = normalize(vec3(-0.6, 0.3, -0.2));
  float d = 0.25 + 0.65 * max(dot(n, l1), 0.0) + 0.2 * max(dot(n, l2), 0.0);
  float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
  vec3 c = uColor * d + vec3(0.55, 1.0, 0.75) * rim * 0.45;
  float band = smoothstep(uClipY.y - 0.002, uClipY.y, vY);
  c = mix(c, uCut, band);
  fragColor = vec4(c * uAlpha, uAlpha);
}`;
let meshProg;
function initMesh() { meshProg = program(MESH_VS, MESH_FS); }
function meshModel(vbuf, fbuf) {
  const vao = gl.createVertexArray(); gl.bindVertexArray(vao);
  const vb = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(vbuf), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 24, 0);
  gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 3, gl.FLOAT, false, 24, 12);
  const ib = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint32Array(fbuf), gl.STATIC_DRAW);
  gl.bindVertexArray(null);
  const v = new Float32Array(vbuf);
  let lo = [1e9, 1e9, 1e9], hi = [-1e9, -1e9, -1e9];
  for (let i = 0; i < v.length; i += 6) for (let k = 0; k < 3; k++) { lo[k] = Math.min(lo[k], v[i + k]); hi[k] = Math.max(hi[k], v[i + k]); }
  return { vao, count: new Uint32Array(fbuf).length, lo, hi };
}
function drawMesh(m, cam, o = {}) {
  gl.viewport(0, 0, W, H);
  if (o.clear !== false) { gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); }
  gl.useProgram(meshProg);
  gl.uniformMatrix4fv(gl.getUniformLocation(meshProg, 'uView'), false, colMajor(cam.view()));
  gl.uniformMatrix4fv(gl.getUniformLocation(meshProg, 'uProj'), false, perspective(cam.fov, W / H));
  const c = o.color || [0.45, 0.82, 0.55];
  gl.uniform3f(gl.getUniformLocation(meshProg, 'uColor'), c[0], c[1], c[2]);
  gl.uniform1f(gl.getUniformLocation(meshProg, 'uAlpha'), o.alpha ?? 1);
  gl.uniform2f(gl.getUniformLocation(meshProg, 'uClipY'), -10, o.clipY ?? 10);
  const cut = o.cut || [1.0, 0.85, 0.4];
  gl.uniform3f(gl.getUniformLocation(meshProg, 'uCut'), cut[0], cut[1], cut[2]);
  gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL);
  if ((o.alpha ?? 1) < 1) { gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); } else gl.disable(gl.BLEND);
  gl.bindVertexArray(m.vao); gl.drawElements(gl.TRIANGLES, m.count, gl.UNSIGNED_INT, 0); gl.bindVertexArray(null);
  gl.disable(gl.DEPTH_TEST);
}
// a framed 3D window: dark glass panel, the GL layer clipped to it, thin border
function glWindow(x, y, w, h, cam, alpha = 1, label = null) {
  ctx.save(); ctx.globalAlpha *= alpha;
  ctx.shadowColor = 'rgba(0,0,0,0.55)'; ctx.shadowBlur = 50; ctx.shadowOffsetY = 18;
  rrect(x, y, w, h, 26); ctx.fillStyle = 'rgba(6,12,10,0.92)'; ctx.fill();
  ctx.shadowColor = 'transparent';
  ctx.save(); rrect(x, y, w, h, 26); ctx.clip(); ctx.drawImage(glc, cam ? cam.ox : 0, cam ? cam.oy : 0); ctx.restore();
  rrect(x, y, w, h, 26); ctx.lineWidth = 1.5; ctx.strokeStyle = 'rgba(255,255,255,0.16)'; ctx.stroke();
  if (label) { chip(label, x + 22, y + 20, { size: 20, fill: 'rgba(0,0,0,0.45)', stroke: 'rgba(255,255,255,0.18)', color: COL.dim, weight: 600 }); }
  ctx.restore();
}
// draw the GL layer onto the main canvas, shifted by the camera's screen offset
function blitGL(alpha = 1, cam = null) { ctx.save(); ctx.globalAlpha *= alpha; ctx.drawImage(glc, cam ? cam.ox : 0, cam ? cam.oy : 0); ctx.restore(); }

// ------------------------------------------------------------------------------------------------ 3D overlays (2D canvas)
function line3(cam, a, b, color, w = 2, alpha = 1) {
  const p = cam.project(a), q = cam.project(b); if (!p || !q) return;
  ctx.save(); ctx.globalAlpha *= alpha; ctx.strokeStyle = color; ctx.lineWidth = w; ctx.lineCap = 'round';
  ctx.beginPath(); ctx.moveTo(p[0], p[1]); ctx.lineTo(q[0], q[1]); ctx.stroke(); ctx.restore();
}
function boxCorners(b) {
  const r = b.yaw_deg * Math.PI / 180, c = Math.cos(r), s = Math.sin(r), out = [];
  for (let k = 0; k < 8; k++) {
    const lx = ((k & 1) ? 0.5 : -0.5) * b.size[0], ly = ((k & 2) ? 0.5 : -0.5) * b.size[1], lz = ((k & 4) ? 0.5 : -0.5) * b.size[2];
    // local x', z' rotated by yaw about +Y (x' = cos x - sin z ... inverse of SplatCrop.localX)
    out.push([b.center[0] + c * lx + s * lz, b.center[1] + ly, b.center[2] - s * lx + c * lz]);
  }
  return out;
}
const BOX_EDGES = [[0, 1], [2, 3], [4, 5], [6, 7], [0, 2], [1, 3], [4, 6], [5, 7], [0, 4], [1, 5], [2, 6], [3, 7]];
function box3(cam, b, color, w = 3, alpha = 1, draw = 1) {
  const c = boxCorners(b);
  BOX_EDGES.forEach(([i, j], k) => {
    const e = clamp(draw * 12 - k);
    if (e <= 0) return;
    const a = c[i], q = c[j];
    line3(cam, a, [a[0] + (q[0] - a[0]) * e, a[1] + (q[1] - a[1]) * e, a[2] + (q[2] - a[2]) * e], color, w, alpha);
  });
}

// ------------------------------------------------------------------------------------------------ assets
const ASSETS = {};
async function loadBin(name) { const r = await fetch('assets/' + name); return await r.arrayBuffer(); }
function loadImg(src) { return new Promise((res) => { const i = new Image(); i.onload = () => res(i); i.onerror = () => res(null); i.src = src; }); }

// ------------------------------------------------------------------------------------------------ scene registry
const SCENES = {};
function scene(name, dur, fn) { SCENES[name] = { dur, fn }; }
window.renderFrame = function (name, t, quality = 0.92) {
  const s = SCENES[name];
  ctx.save(); s.fn(t); ctx.restore();
  footnote();
  return main.toDataURL('image/jpeg', quality);
};
window.sceneList = () => Object.entries(SCENES).map(([k, v]) => [k, v.dur]);
