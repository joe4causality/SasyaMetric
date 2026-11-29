// loads the real SasyaMetric scan data used by the scenes
'use strict';
const D = {};
window.loadAll = async function () {
  await Promise.all([...document.fonts].map(f => f.load()));
  for (const w of [300, 400, 500, 600, 700]) await document.fonts.load(`${w} 20px Inter`);
  for (const w of [600, 700, 800]) await document.fonts.load(`${w} 20px InterDisplay`);
  initGL();
  D.info = await (await fetch('assets/info.json')).json();
  D.crop = splatModel(await loadBin('crop.bin'));
  D.labels = new Uint8Array(await loadBin('crop_labels.bin'));
  D.full = splatModel(await loadBin('full.bin'));
  D.plantMesh = meshModel(await loadBin('plantmesh_v.bin'), await loadBin('plantmesh_f.bin'));
  D.potMesh = meshModel(await loadBin('potmesh_v.bin'), await loadBin('potmesh_f.bin'));
  D.hull = new Float32Array(await loadBin('hull_lines.bin'));
  D.cams = new Float32Array(await loadBin('cams.bin'));
  D.points = new Float32Array(await loadBin('points.bin'));
  D.photos = {};
  for (const k of [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200, 220, 240, 260, 280, 299]) D.photos[k] = await loadImg(`assets/photos/${String(k).padStart(3, '0')}.jpg`);
  D.logo = await loadImg('assets/logo.png'); // round app icon (android/.../drawable-nodpi/sasyametric_logo.png)
  // phone screenshots / clips (optional until captured)
  D.shots = {};
  D.clips = {};
  try {
    const man = await (await fetch('assets/screens/manifest.json')).json();
    for (const s of man.shots) D.shots[s] = await loadImg(`assets/screens/${s}.jpg`);
    for (const [c, n] of Object.entries(man.clips)) {
      D.clips[c] = [];
      for (let i = 0; i < n; i++) D.clips[c].push(await loadImg(`assets/clips/${c}/${String(i).padStart(4, '0')}.jpg`));
    }
  } catch (e) { /* not captured yet */ }
  // plant centre (from the plant mesh) for framing
  const m = D.plantMesh;
  D.plantCenter = [(m.lo[0] + m.hi[0]) / 2, (m.lo[1] + m.hi[1]) / 2, (m.lo[2] + m.hi[2]) / 2];
  return { crop: D.crop.n, full: D.full.n, shots: Object.keys(D.shots).length, clips: Object.keys(D.clips).length };
};
