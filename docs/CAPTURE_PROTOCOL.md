# Capture protocol: potted plants

Aim for repeatable captures that train well and measure accurately.

## Setup (once per session)

| Factor | Recommendation | Why |
|---|---|---|
| Light | Diffuse and even (overcast, a grow room with diffusers, or a light tent). No direct sun and no moving shadows. | 3DGS bakes in lighting; ARCore needs exposure stability |
| Air | Fans and HVAC vents off and doors closed | Moving leaves cannot be reconstructed |
| Under the pot | A textured, non-repeating mat (newspaper, printed pattern, coarse fabric) at least 2× the pot diameter | Gives ARCore tracking features and seeds the splats |
| Background | Matte and uncluttered. Avoid mirrors, glass and screens | Reflections create floaters |
| Scale reference | **Measure the outer pot-rim diameter with calipers (mm)**, or place a rigid scale bar with two marked points 100–300 mm apart near the pot | Used in the two-point rescale step (Phase 3) |
| Plant ID | Write it on a label visible in the first frames, or note it next to the `scan_id` | Links scans to ground-truth data |

## Recording (60–110 s is ideal; the limit is 120 s)

1. Open **New scan**. Move the phone slowly side to side until the hint says *Tap the plant / pot*.
2. **Tap the pot.** A green ring marks the scan centre. Tap again to move it.
3. Press **●** and walk around the plant at **30–60 cm** while keeping the whole plant in view:
   - **Loop 1, low:** camera near pot height, looking slightly down (side views; the outer ring of the coverage map).
   - **Loop 2, oblique:** about 30° above (middle ring).
   - **Loop 3, high:** looking down from above the canopy (inner ring).
   - Optionally a few close passes over fine structures (tillers, petioles, panicles).
4. Move **slowly and smoothly**, about one loop every 25–35 s. Turn your body, not your wrist. If the hint says *slow down* or *tracking lost*, pause, then go back to an area you have already covered.
5. Press **■** when the ring is mostly green (≥ 80 %), or let it stop automatically at 120 s.

## Accept or redo

The scan screen shows quality checks. Redo the capture if:
- fewer than 80 keyframes, or coverage below 60 %;
- median reprojection error above 2 px (ARCore drifted; usually from fast motion or too little texture);
- `tools/verify_scan.py` overlays show points visibly off their features.

## Two-point scale step (Phase 3), good practice

- Prefer the **longest well-defined distance** you measured: pot-rim diameter across the centre, or the scale-bar marks. A 1 mm picking error on a 150 mm reference is a 0.7 % scale error.
- Pick on sharp, high-contrast points (rim edge, printed marks), not on blurry edges.
- Enter whole millimetres (10–2000).
