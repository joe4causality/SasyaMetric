# SasyaMetric: architecture and roadmap

SasyaMetric is an Android app that reconstructs a potted plant as a 3D Gaussian Splatting (3DGS) scene, entirely on the phone, and measures morphological traits from it.

## 1. Requirements → components

| # | Requirement | Component | Phase |
|---|---|---|---|
| 1 | Multi-view video with pose, < 120 s | ARCore capture: keyframes, poses, intrinsics, feature points | **1 (done)** |
| 2 | 3DGS from the video | Brush (Rust + wgpu/Vulkan + Burn) compiled for Android, called through JNI | 2 |
| 3 | Pick two points, enter real distance (integer mm, 10–2000) | Splat viewer with ray picking + numeric dialog | 3 |
| 4 | Rescale/transform the scene to real-world units | Uniform similarity transform applied to the splats; stored in `scene.json` | 3 |
| 5 | Manual 3D segmentation with categories (reuse an existing category or add a new one) | Selection tools + per-splat label buffer + category manager | 4 |
| 6 | Volume, surface area, height per segment; point-to-point distance | Trait engine (opacity field → surface nets mesh, convex hull) + viewer distance | 5 |
| 7 | Everything on-device | No server and no desktop step in the pipeline (the PC is only used to check results) | all |

```
 ┌────────────┐   keyframes + ARCore poses   ┌─────────────┐   splats.ply   ┌────────────────────┐
 │ 1 Capture  │ ───────────────────────────▶ │ 2 Train 3DGS│ ─────────────▶ │ 3 Viewer           │
 │ ARCore VIO │   COLMAP / Nerfstudio files  │ Brush (JNI) │                │  pick 2 pts → mm   │
 └────────────┘   + feature points (init)    └─────────────┘                │  rescale transform │
                                                                             └─────────┬──────────┘
                                         ┌────────────────────┐  labels.u16   ┌────────▼──────────┐
                                         │ 5 Traits           │ ◀──────────── │ 4 Segment         │
                                         │ height/vol/area/dist│               │ categories+inst.  │
                                         └────────────────────┘               └───────────────────┘
```

## 2. Key design decisions

1. **ARCore poses replace Structure-from-Motion.** A COLMAP run takes minutes to hours and is impractical on a phone. ARCore's visual-inertial odometry already gives, for every frame, a camera pose that is approximately **metric**, **gravity-aligned (+Y up)** and consistent with its intrinsics. The app writes these poses directly as a COLMAP model plus Nerfstudio `transforms.json`, so a 3DGS trainer can start immediately. ARCore's feature points (with their 2D observations) seed the Gaussians.
2. **Brush for on-device training.** Brush is Apache-2.0, trains on Android through WebGPU/Vulkan (no CUDA), and reads COLMAP or Nerfstudio data. We compile its training crates into a `.so` with `cargo-ndk` and call them from Kotlin through a thin JNI wrapper. Brush's desktop build runs the same code on the RTX 5070 Ti, which makes it a reference for checking results.
3. **Our own splat viewer for interaction.** Picking, lasso selection and label colouring need tight control, so Phase 3 adds a native OpenGL ES 3.2 (or Vulkan) splat renderer rather than reusing Brush's egui viewer.
4. **Open formats at every step.** These are COLMAP, Nerfstudio, standard 3DGS PLY, JSON and CSV. Any step can be checked or redone on the PC.
5. **The scale reference is still required.** ARCore scale is usually within a few percent, but trait measurements need better. The two-point step (pot rim diameter measured with calipers) is the authoritative scale. The app shows the correction factor and warns if it falls outside 0.8–1.25, which signals a bad capture or a wrong pick.

## 3. Coordinate conventions

| Item | Convention |
|---|---|
| World | ARCore world frame: metres, right-handed, **+Y up (gravity)**, origin at session start |
| ARCore `Camera.getPose()` | camera→world; OpenGL camera axes (+X right, +Y up, −Z forward) **relative to the CPU image readout** (sensor orientation, not screen) |
| `transforms.json` | camera→world, OpenGL axes (identical to the ARCore pose matrix) |
| COLMAP `images.txt/bin` | world→camera, OpenCV axes (+X right, +Y down, +Z forward): `w2c = inv(c2w_gl · diag(1,−1,−1))` |
| Intrinsics | `Camera.getImageIntrinsics()`; pixels of the saved CPU image, origin at the top-left |
| Saved images | sensor orientation (usually landscape even when the phone is held in portrait); this is consistent with the poses, so nothing is rotated |

A unit test checks these conversions (`core/src/test/.../DatasetWriterTest.kt`): synthetic ARCore poses, including the 90° portrait roll, must reproject with < 1e-6 px error through an independent OpenGL-style projection. `tools/verify_scan.py` runs the same checks on real scans.

## 4. Phase 1: capture (implemented)

**Flow:** permission → ARCore install check → session → *tap the pot* (hit test against plane / depth / feature point; if nothing is hit, a point 0.5 m ahead is used) → record → stop (or automatic stop at 120 s or 300 keyframes) → write the dataset → scan detail screen.

**Camera config:** back camera at 30 fps, choosing the largest CPU image up to 1920 px wide (usually 1920×1080 or 1440×1080). Autofocus is on by default for close-range plants and can be switched off. Depth mode `AUTOMATIC` is used when the phone supports it (better taps on the pot). Light estimation is off.

**Keyframe selection (`ScanRecorder`):**
- candidate when the camera has moved ≥ 4 cm or turned ≥ 6° since the last keyframe, and at least 150 ms have passed (≤ 6.6 keyframes/s). With the 3 cm / 5° spacing of v0.1.0, the 300-keyframe cap was reached at 104 s on the first Pixel 9 scan, before the top loop was finished;
- blur gate: the variance of the Laplacian on the luma's central 60 % must be ≥ 0.55 × its running average, but a candidate is never rejected more than 4 times in a row;
- back-pressure: candidates are skipped while ≥ 6 JPEGs are waiting to be written (the hint asks the user to slow down);
- only frames with `TrackingState.TRACKING` are used.

**Coverage guidance:** 24 azimuth sectors × 3 elevation bands (side < 20°, oblique 20–45°, top ≥ 45°) around the tapped centre, drawn as a ring. The on-screen hint names the band with the least coverage.

**Threads:** ARCore runs on the GLSurfaceView thread, which only copies the YUV planes. A single background thread does NV21 → JPEG encoding and samples feature-point colours. The dataset files are written on a finalize thread after the image queue has drained.

**Feature-point hygiene (v0.1.1):** ARCore sometimes reports NaN for a point it has lost; the first Pixel 9 scan had 7 such points out of 3,621. Non-finite points are ignored, so the last finite estimate is kept. At export, points whose final position reprojects more than 10 px from their observations on average (ARCore moved them after observing them) are dropped from the starting point cloud; that was 248 points, about 7%, on the first scan. `tools/clean_scan.py` applies the same repair to scans from v0.1.0.

**Outputs:** see `data/README.md`. `scan.json` also records the device, camera config, focus/depth mode, coverage fractions, median and p90 reprojection error of the ARCore points (a measure of drift), and pipeline status flags.

## 5. Phase 2: on-device 3DGS training (done)

**Staged plan.** Each stage removes one risk before the next one is built.

| Stage | Goal | Tooling | Exit criterion |
|---|---|---|---|
| 2a | Reference result on the PC: does an ARCore scan train well? How many steps and what resolution are needed? | `tools/phase2_setup.sh` (Rust, cargo-ndk, NDK, Brush source in `third_party/brush`, prebuilt Brush desktop), `tools/brush_train_desktop.sh` | Scan 3 trains to a clean plant. Note step count, time and splat count. |
| 2b | Can the Pixel 9's Mali-G715 run Brush training through wgpu/Vulkan? How fast, how much memory, how hot? | `native/plantsplat-train` (our wrapper around Brush's `brush-process`) built as `plantsplat-train-cli` for the PC and arm64 (`tools/build_train_native.sh`), run with identical settings via `tools/train_native.sh pc\|phone`. On the phone it runs inside the app sandbox (`adb run-as`). | Training runs on the phone without driver errors. Note steps/s, PSNR on held-out views, peak memory and thermal status vs. the PC. |
| 2c | Training inside SasyaMetric | The same crate as a `cdylib` + JNI bridge (`android_jni.rs`) + foreground service (`TrainingService`) | "Train" on the scan screen produces `models/<scan_id>/run_<time>/splat_<steps>.ply` on the phone, with the screen off |

**Why not Brush's own Android app for 2b:** it is a full egui/GameActivity app built with Gradle 8.7, AGP 8.5 and compileSdk 34, and Gradle 8.7 cannot run on the JDK 25 bundled with current Android Studio. Our CLI exercises the same training code with no Gradle and no UI, and it becomes the core of 2c.

**Why build inside Brush's workspace:** Brush patches wgpu, cubecl and burn through `[patch]` sections and a Cargo.lock in its workspace root, and those only apply to workspace members. `build_train_native.sh` copies `native/plantsplat-train` to `third_party/brush/apps/plantsplat-train` and adds it to `members`.

**Stage 2a result (scan_20261123_225517, Brush v0.3.0 desktop, RTX 5070 Ti):**
- 10k steps at 960 px gave 152,249 splats (SH 3) in about 130 s of training, with peak GPU memory of 918 MiB.
- Brush keeps the ARCore world frame (metres, +Y up), so no transform is needed between capture and measurement.
- Rendering the model from training poses reproduces the geometry (plant, pot and mat aligned with the photos), but fine detail is soft and low side views are streaky.
- One cause: with Brush's default `growth_stop_iter` of 15,000, a 10k-step run never stops densifying. `plantsplat-train` therefore defaults the growth stop to 60 % of the steps.
- Other candidates to test: step count, resolution, and ARCore pose noise (about 2.4 px median). Brush has no pose refinement.

**Stage 2b, PC baseline with `plantsplat-train` (Brush main d43bd1e, same scan, RTX 5070 Ti):**

| Setting | Result |
|---|---|
| 10k steps, 960 px, SH 3, growth stop 6k, every 10th image held out | 79 s of training; 341k splats; **held-out PSNR 24.0 dB, SSIM 0.85** (21.1 / 22.6 / 23.3 / 23.7 / 24.0 dB at 2k / 4k / 6k / 8k / 10k); peak GPU memory 2.6 GB (about 1.25 GB while training) |

This is the reference the phone run is compared against.

**Stage 2b result, ON THE PHONE (Pixel 9, Android 17, Mali-G715, Vulkan; same scan; run inside the app sandbox):**

| Setting | Result |
|---|---|
| 3k steps, 960 px, SH 3, growth stop 1.8k, every 10th image held out | Works with no driver errors. 678 s of training (708 s wall); about 4–5 steps/s, falling as the splat count grows; 28.5k splats; **held-out PSNR 21.6 dB, SSIM 0.78** (17.9 / 20.2 / 21.0 / 21.4 / 21.6 dB at 0.6k / 1.2k / 1.8k / 2.4k / 3k). Process memory about 1.0 GB steady (2.3 GB peak during image loading). Battery temperature 27.5 → 32.8 °C over 12 min, thermal status 0 (no throttling). |

The phone runs about 34× slower than the RTX 5070 Ti per step at similar splat counts, with the same quality per step. Extrapolating, the PC-quality setting (10k steps, about 340k splats) would take more than 1.5 h on the phone, so phone defaults need a smaller budget: lower resolution (640–800 px), a splat cap (about 100–200k), lower SH degree, fewer steps, and later possibly cropping training images to the plant region. **Calibration of the Standard profile (6k steps, 800 px, SH 1, ≤200k splats, growth stop 3.6k; same scan):**

| | Training time | Splats | Held-out PSNR / SSIM | Memory | Thermal |
|---|---|---|---|---|---|
| Pixel 9 | **26.7 min** (27.3 min wall) | 130k | **22.55 dB / 0.805** | 0.78 GB steady | battery 30.5 → 37.7 °C, status 0 (no throttling) |
| RTX 5070 Ti (same settings) | 24 s | 130k | 22.55 dB / 0.805 | 0.55 GB | – |

The phone and the PC give numerically identical quality: same code, same seed, about 66× slower on the phone at these settings. Phone speed is about 5–6.6 steps/s while the model is small and about 3 steps/s at 130k splats.

**Decision: phone training profiles**

| Profile | Steps | Max res | SH | Max splats | Growth stop | Phone time | Use |
|---|---|---|---|---|---|---|---|
| Quick | 3,000 | 640 px | 1 | 100k | 1,800 | about 8–10 min (estimate; 3k steps at 960 px/SH 3 measured 11.3 min) | preview, re-captures |
| **Standard (default)** | **6,000** | **800 px** | **1** | **200k** | **3,600** | **about 27 min (measured)** | measurements |
| High | 10,000 | 960 px | 3 | 350k | 6,000 | more than 1.5 h (extrapolated) | optional, charger required |

Why SH 1 is fine for phenotyping: the SH degree only affects view-dependent colour. The geometry that height, volume and surface area are computed from (means, scales, rotations, opacities) is trained the same way. The gap to the PC 10k reference (24.0 dB) comes from more splats and steps, not colour model capacity.

Next speed-up to evaluate: crop each training image to the projected plant region (scan centre + radius) so the GPU's effort goes into the plant rather than the room. This is expected to cut time or add plant detail at the same budget. Note for Android builds: Brush main's `rrfd` crate does not compile for Android at d43bd1e, so `build_train_native.sh` stubs out its unused file picker (see `third_party/PATCHES.md`).

Brush is pinned to the commit recorded in `third_party/BRUSH_COMMIT.txt`. Its internal crate APIs change often, so the commit is only moved on purpose.


**Stage 2c result (app v0.2.0, Pixel 9, Standard profile, scan_20261123_225517):**

| | In-app run (Train button) | CLI run on the phone, same profile |
|---|---|---|
| Training / wall time | 26.2 min / 26.2 min (1,570 s / 1,572 s: no pauses) | 26.7 min / 27.3 min |
| Splats | 129,762 (11.9 MB PLY) | 130,247 |
| Opaque splats (opacity > 0.5) within 0.25 m of the scan centre | 4,667 | 4,765 |
| Distance to the other model's nearest opaque splat (plant region) | median 4.5 mm, p90 13.7 mm | median 4.4 mm, p90 14.7 mm |

The two models agree to about one splat spacing (median neighbour spacing within a model: 4.3 mm). They are not bit-identical because the app trains on all images, while the CLI run held out every 10th for evaluation; the app computes no held-out PSNR. `scan.json` on the phone was updated (`status.trained = true`, `training` object). Only about 3.6 % of all splats are opaque splats near the plant; the rest model the room, which strengthens the case for cropping training images to the plant (see the speed-up note above).

The phone's logcat had rotated before this run was pulled, so from app v0.2.1 the service also writes `progress.csv` into each run folder every 10 s (step, steps/s, splats, battery °C, thermal status) and puts `peak_battery_c` and `max_thermal_status` into `train.json`.

**Crop box (finished model; app v0.2.2):** the trained model contains the whole room (on scan_20261123_225517 only about 1,000 of 130k splats are opaque splats on the pot and plant). The crop has to work for any object, not only potted plants, so it is a plain box that the user can edit; nothing is detected automatically unless asked for:

- **Default:** right after training, the model is cropped to a **500 × 500 × 500 mm cube centred on the focus point** (`scan.json` `scan_center`, where the capture was aimed). The box is upright (ARCore +Y = gravity), so a box is centre + size + one rotation about +Y; the default has its axes along the ARCore world X/Z.
- **Crop box editor** (scan screen → *Edit crop box*): width, depth and height (10–3000 mm), position of the centre along the box's own axes (shown as the offset from the focus point), and rotation about the vertical, each with −/+ buttons in steps of 1, 10 or 50 mm (1°, 5°, 15°). It shows, live and fixed above the scrolling controls: a **top**, a **side** (from the front) and an **isometric** view (from front-right-above) of the model in the box's axes, centred on the focus point (inside the box in colour, outside dimmed, box in yellow with hidden edges dashed in the isometric view, focus point as a white cross, 10 cm bar in the top and side views; tap a view to enlarge it). Each view has an **axis frame** showing the + direction of the controls: x′ red (right), y green (up), z′ blue (front); an axis pointing at the viewer is drawn as ⊙. Below the controls, the box and the same three axis arrows (from the box centre, 10 cm) are drawn on four photos from different sides, turned upright (the camera stores portrait photos sideways). The splat count is live too. Rotation + is anticlockwise seen from above; because the views use the box's axes, the scene turns the other way in them. *Apply crop* writes the crop; *Reset* returns to the 500 mm cube.
- **Fit to object (optional button):** a tight box around an object standing on a surface at the focus point: support surface = densest 1 cm layer of opaque splats within 0.30 m, at or below the focus point; object = opaque splats above it connected through 1 cm voxels (2-voxel gaps allowed, growth limited to 0.35 m) to the focus point; box = smallest-footprint rotation about +Y, full extent + 2 cm, bottom 1 cm below the surface. Only this mode reports "possible cut" warnings (opaque splats within 3 cm outside a side or top face), because only here the object is known. On scan_20261123_225517 it gives 18.7 × 15.7 cm, 20.9 cm tall, 9,784 splats.
- **Result on scan_20261123_225517 (default cube):** 32,730 of 129,762 splats kept (25 %), 3,682 of them opaque: plant, pot, tabletop around it and some of the table's underside, which the editor can trim (e.g. *Down ↔ up* and *Height*).
- **Safety check (any object):** the focus point is where the capture was aimed, so a box that does not contain it has almost certainly cut the object. The editor warns live and asks for confirmation before applying such a box, and the crop records a warning that the scan screen shows. Found in testing: a box placed 29 cm to the side (keeping only 72 of the plant's 757 opaque splats) looked correct in a single photo because of perspective; only the top and side views showed the problem.
- **Files:** `<model>_crop.ply` (same PLY layout; a header comment records the box and how it was made) and `crop_box.json` (box at full precision so `crop_model.py --box` reproduces the phone's crop exactly, `source` = `default_cube` / `manual` / `fit`, focus point, counts, warnings) in the model's run folder; `scan.json` gets `status.cropped` and a `crop` object. The full model is always kept, so the box can be changed any time. A failed crop is saved as `crop_error.txt` and shown on the scan screen with buttons to retry or edit.
- **Code:** `core/SplatCrop.kt` (box, default cube, crop, fit, cut check), `core/SplatPly.kt` (memory-mapped PLY, byte-exact subset write), `core/CropPreview.kt` (top/side rendering, photo projection, upright rotation, view choice), `ui/CropEditorScreen.kt`; `tools/crop_model.py` is the PC twin (same defaults, `--fit`, `--box`, preview image) and gives byte-identical crops. JVM tests: `SplatCropTest`, `CropPreviewTest`.

Cropping the finished model does not add detail; cropping the training images to the box would (≈2.4× finer image detail on the plant) and remains an option if measurements turn out too coarse. Phase 3's viewer opens the cropped model.

**Stage 2c design:**

```
ScanDetailScreen ─ TrainCard (profile chips, Train/Retrain, progress, Cancel)
        │ start / cancel (Intent)                ▲ StateFlow<TrainStatus> (TrainingRepository)
        ▼                                        │
TrainingService  (foreground, type specialUse, partial wake lock ≤ 4 h, ongoing notification + Cancel action)
        │ nativeStart(...) once, then nativeStatus() every 1 s, nativeCancel()
        ▼
libplantsplat_train.so  (Rust cdylib: android_jni.rs → plantsplat_train::train → Brush brush-process, wgpu/Vulkan)
```

- **Native library:** the same `native/plantsplat-train` crate as the CLI, built as a `cdylib` too. `src/android_jni.rs` exports three JNI functions for `com.plantsplat.app.train.NativeTrainer`:
  - `nativeStart(scanDir, outDir, steps, maxRes, sh, maxSplats, growthStop, evalSplitEvery) → Int` (0 started, 1 already running, 2 bad arguments, 3 thread failure);
  - `nativeStatus() → String` (JSON: `phase` idle/starting/loading/training/done/error/cancelled, `iter`, `total`, `train_s`, `steps_per_s` and `eta_s` over windows of at least 3 s, `splats`, `psnr`/`ssim` if evaluation is on, `wall_s`, `running`, `message`, `out`);
  - `nativeCancel()`.

  Training runs on its own thread with a 32 MB stack; panics are caught and reported as `error`. There are no callbacks into the JVM: Kotlin polls, which keeps the JNI surface to three string functions. Logging goes to logcat under the tag of each Rust module (via `android_logger`).
- **Packaging:** `tools/build_train_native.sh` builds the crate for `aarch64-linux-android` (API 30), strips the library and the CLI with the NDK's `llvm-strip --strip-unneeded`, and copies `libplantsplat_train.so` into `android/app/src/main/jniLibs/arm64-v8a/`, where AGP packages it. That folder is git-ignored (build output). The app shows an explanatory message instead of the Train button if the library is missing.
- **Service:** `TrainingService` runs one training at a time. It starts in the foreground immediately (as Android requires), takes a partial wake lock (4 h safety timeout) so training continues with the screen off, updates the notification every 3 s (step, ETA, splats) and offers a Cancel action. `START_NOT_STICKY`: if Android kills the process, the run is lost and its folder is ignored, never half-used.
- **Output location:** `<filesDir>/models/<scan_id>/run_<yyyyMMdd_HHmmss>/splat_<steps>.ply` plus `train.json` (profile, steps, resolution, SH, splat count, train and wall time, device, finish time). Models are kept **outside** the scan folder because Brush mounts the scan folder as its dataset and could pick up an old PLY as initial splats on a retrain. Each run trains into a fresh folder. Only after success does `ScanRepository.commitModelRun` delete older runs and record the model in `scan.json` (`status.trained = true`, `training` object). A cancelled or failed retrain therefore never destroys the existing model. Deleting a scan deletes its models.
- **PLY format:** Brush's export, the standard INRIA 3DGS layout (positions, SH DC + rest, opacity logit, log-scales, quaternion). It opens in Brush and SuperSplat on the PC and is the input to Phase 3.
- **Profiles:** Quick, Standard (default) and High as decided above; growth stops at 60 % of the steps. No held-out evaluation in the app (all images train); quality numbers come from the CLI runs.
- **Thermals:** the Standard run never left thermal status 0 (battery peaked at 37.7 °C), so the service does not throttle or pause yet. If High runs or other phones throttle, the plan is to pause at `THERMAL_STATUS_SEVERE` and resume below it.
- **Main risk retired:** Brush's wgpu/Vulkan path works on the Pixel 9 (Mali-G715) with no driver errors. Other GPUs (Adreno, Xclipse) are untested.
- **Target device:** Google Pixel 9 on Android 17 (Tensor G4, Mali-G715, Vulkan 1.3, 12 GB RAM). Standard uses about 0.8 GB.

## 6. Phase 3: viewer, picking and rescale (app v0.3.0; working on the Pixel 9)

Scan screen → **3D viewer · scale**. The viewer shows the cropped model (the full model if there is no crop) in the ARCore frame.

**First on-device result (scan_20261123_225517, 2026-11-24):** the viewer rendered the crop and picking worked on the phone. One reference along the ruler on the placemat (picked points 7–8 mm above the table surface): 146.66 mm in the model, 147 mm real, so the scale factor was ×1.0023; ARCore's own metric scale was off by only 0.23 %. The scaled model was checked on the PC: positions equal s·(p − focus point) to 7 nm, log-scales shifted by ln s, everything else unchanged, and the reference measures 147.00 mm in it. Next check: measure the pot diameter in the viewer after scaling and compare it with a calliper reading.

- **Renderer** (`viewer/SplatRenderer.kt`, OpenGL ES 3.0): per-splat data in an RGBA32F texture (4 texels per splat: position + opacity, covariance, colour), one instanced quad per splat drawn in back-to-front order from an index buffer. The vertex shader projects each 3D covariance to a 2D ellipse (EWA: `Σ₂D = J W Σ Wᵀ Jᵀ + 0.3 I`, J = Jacobian of the perspective projection, W = view rotation), finds its axes from the 2D eigen-decomposition and stretches the quad over ±2 units (2.8 σ). The fragment shader evaluates `opacity · exp(−|p|²)` and blends premultiplied (`ONE, ONE_MINUS_SRC_ALPHA`). Colour = SH DC term (no view-dependent colour yet). Shader compile or GL errors are shown on screen. Covariances come from `scale_*` (log scales) and `rot_0..3` = (w, x, y, z), checked against Brush's `brush-serde` import/export.
- **Sorting:** `DepthSorter`, a 16-bit counting sort on camera-space depth, runs on a background thread after every camera change (latest view wins); 0.7 ms for 19.6k splats on the PC.
- **Camera** (`OrbitCamera`): orbit around a target, +Y up; one-finger drag orbits, pinch zooms, two-finger drag pans (the scene follows the fingers at the target depth), double tap resets. Projection and tap rays share one focal length; a JVM test checks that the ray through a pixel projects back to that pixel to 1e-6 px.
- **Check without a GPU:** a CPU copy of the shader maths (same formulas) rendered scan_20261123_225517's crop correctly from three sides (leaves, pot, placemat and ruler recognisable), which confirms the quaternion order, covariance projection, colour, opacity and blending.
- **Picking** (`SplatPick`): a tap casts a ray; every splat within 3 σ of it contributes `α = opacity · exp(−½ m²)` at its closest approach (m = Mahalanobis distance), in order of distance; the picked point is where accumulated opacity reaches 0.5, i.e. the surface as rendered, so faint floaters in front are passed through. Test: a tap passes a 5 % floater and lands on the wall behind it to within 4 mm. On the real crop a pick takes about 25 ms (PC).
- **Rescale:** the user picks A and B, sees their model distance, types the real distance (whole mm, 10–2000, enforced) and adds the pair as a reference; more pairs can be added and their factors `s = real / model` are averaged (spread shown). Warnings: factor outside 0.8–1.25 (ARCore's own scale is usually within a few per cent, so this suggests a mis-pick or typo), and references disagreeing by more than 3 %. **Apply scale** writes `<viewer model>_scaled.ply` with `p' = s · (p − focus point)` and `log σ' = log σ + ln s` (rotations, opacities, SH unchanged): true scale, metres, origin at the focus point, axes as ARCore (+Y up = gravity). `scale.json` records the factor, every reference (points in the ARCore frame, model and real mm), the pivot, the 4×4 transform and warnings; `scan.json` gets `status.scaled` and a `scale` object. The originals are kept. After a scale is applied, the viewer also shows each A–B distance with that scale, which gives an independent check (e.g. the ruler's length after scaling by the pot diameter).
- **Save 3D model** (scan screen, app v0.6.1): copies the scaled model (normally the cropped one) to the phone's public `Download/PLY_SasyaMetric/` (`PLY_SasyaARmetric` for SasyaARmetric) as `<scan_id>_<model>_scaled.ply`, e.g. `scan_20261123_225517_splat_6000_crop_scaled.ply`, so file managers, AnExplorer, Drive and headset viewers can open it. It uses MediaStore (`ScanRepository.saveModelToDownloads`), so no storage permission is needed. Saving the same scan again overwrites the app's earlier copy instead of adding a "(1)" copy. The button is enabled only once a scale has been applied, and the copy stays when the app is uninstalled (the privacy policy says so).
- **Crop and scale together:** editing the crop re-applies an existing scale to the new crop automatically; training a new model clears both.
- **Precision:** picks are as precise as the splats (neighbour spacing about 4 mm on this scan), so long references and two or three of them are recommended.

## 7. Phase 4: manual 3D segmentation with boxes and lassos (app v0.4.1)

Decisions (2026-11-24): segmentation is **box based**, using the same upright box editor as the crop (precise, predictable, works for any object); a **lasso** was added next to it for shapes a box cannot follow. Scan screen → **Segment (box · lasso)**.

- **Segments:** a segment is a category + running number within it ("Plant 1", "Plant 2", "Pot 1") + a colour + a **selection**: an optional upright box (centre, size, rotation about +Y), refined by lasso outlines in order. **New segment** asks for a category (tap one used before; categories are remembered across scans, most recent first; or type a new one: letters, digits, space, - and _, up to 30 characters) and the tool to start with: *Box* (a 200 mm cube at the focus point turned like the crop box) or *Lasso* (empty). Segments can be edited or deleted later; the Box and Lasso tools can be switched at any time while editing.
- **Box tool:** *Use a box* on / off; −/+ controls in 1 / 10 / 50 mm and 1 / 5 / 15° steps; *Start from* the crop box, a 200 mm cube, or *Fit* (the crop's tight object fit); fixed top / side / isometric views with axis frames (zooming in to 0.3 m) and photos with the boxes drawn on them.
- **Lasso tool:** the 3D splat view (the Phase 3 renderer) with the segment's own splats in full colour, other segments tinted, unassigned splats dimmed and the box (if any) in yellow. *Turn / zoom* moves the camera; *Draw outline* turns one-finger drags into an outline (a second finger cancels it). Each outline does one of: **Add** (everything inside is added), **Remove** (taken out) or **Keep inside** (everything outside is dropped). Outlines go through the whole depth of the view, so a part is separated from what is behind it by drawing from two directions (e.g. side, then top with Keep inside) or by keeping a box on. *Undo outline* / *Clear outlines*. Counts and colours update after every outline.
- **Rule:** selection = inside the box (if any), then each outline in order; since v0.5.0 a box limits its segment (outlines act only inside it). Every splat belongs to at most one segment: the **newest** segment whose selection contains its centre, so a large segment can be made first and smaller ones carved out of it later (e.g. "Plant 1" around pot and plant, then "Pot 1"). For a plant, the bottom of its box goes at the soil surface; a side outline's lower edge should stay above the pot rim (or remove the rim with a Remove outline).
- **Frames:** boxes and outlines are stored in the ARCore frame (the same as the crop box) and splats are labelled on the cropped model, so the selections stay valid when the crop or the scale changes; the segment files are then rewritten automatically. An outline is stored with the camera it was drawn from (row-major world → camera matrix, focal length in pixels, view width and height) and its polygon in screen pixels, at full precision, so a reloaded outline selects exactly the same splats. Training a new model clears the segments.
- **Files** (model run folder): `segments.json` (rule, frames incl. `lasso_frame`, scale, per segment: id, name, category, number, colour, kind `box` / `lasso` / `box+lasso`, box or null, lasso steps, splats, opaque splats, file) and one PLY per segment, `seg_NN_<Category>_<n>.ply`, cut from the **scaled** model (metres, true scale, origin at the focus point, +Y up), or from the cropped model with a note if no scale has been applied yet. `scan.json` gets `status.segmented` and a `segments` summary; `/files/categories.json` holds the category list. On the PC, `tools/apply_segments.py <run folder>` re-labels the model from `segments.json` with the same rule and reports whether the counts match the phone (`--write DIR` also writes the segment PLYs).
- **Phone test, box (v0.4.0):** "test_plant 1", box 200 × 200 × 130 mm from 79 to 209 mm above the table → 5,646 splats (590 opaque), identical on the PC.
- **Lasso check on the same model** (app code on the PC, outlines traced around the plant like a finger would, 150 points each): side *Add* alone → 5,804 splats (687 opaque), including 97 opaque splats of the pot rim under the outline's lower edge; side *Add* + top *Keep inside* → 5,581; the user's box + top *Keep inside* → 5,288 (trims the box corners). Labelling 19,592 splats took 2–9 ms; `apply_segments.py` reproduced 5,581 from the saved JSON and wrote an identical segment file.
- **Code:** `core/SplatSegments.kt` (`LassoOp`, `Segment.selects`, assignment, display colours, counts, names, colours, files; `SplatSegmentsTest`), `CropPreview.render` per-point styles, `viewer/SplatViewerView` (draw mode) and `SplatRenderer.setColors`, `ui/SegmentScreen.kt`, `ScanRepository` (categories, segments, regeneration).

## 8. Phase 5: trait measurement (app v0.5.1)

Scan screen → **Traits (height · volume · area)**. For every segment the phone shows each trait on its own row: **height (cm)**, **volume (cm³)**, **surface area (cm²)**, **convex hull volume (cm³)**, **convex hull area (cm²)** and **one-sided leaf area (cm²)** (with a note whether the segment is thin, i.e. where the leaf area is meaningful). A **By category** table above gives the same traits per category: height as the mean (and range) of its segments, the others as totals (hull totals add up each segment's own hull). It is also saved as `traits_by_category.csv` and as `categories` in `traits.json`. Results are stored and re-measured automatically after the segments change. Written in Kotlin (`core/SplatTraits.kt`, `core/ConvexHull.kt`), not a C++ worker as first planned: a 5,600-splat plant takes about 0.6 s on the PC JVM.

**How the surface is made** (from the segment's PLY, i.e. the scaled model in metres):
1. **Opacity field** on a voxel grid (default 1.5 mm; 1 or 2 mm selectable): O(x) = 1 − Π(1 − αᵢ·exp(−½ dᵀΣᵢ⁻¹d)). Every splat is flattened to a disk (its smallest axis set to 0: a splat is a piece of surface) and widened by (voxel/2)² so it is not missed between grid points. Splats with α < 0.01 are ignored. The grid is made coarser if it would exceed 4 M voxels.
2. **Inside** = O ≥ 0.5. Disconnected fragments smaller than 0.5 % of the inside voxels (floaters) are dropped.
3. **Closed hollows are filled**: empty space that cannot be reached from the sides or the top is inside. The object is taken to stand on its lowest point: a ground plane 3 mm above it closes the never-seen underside, so a pot whose wall and soil surface are both reconstructed is measured as a solid, not as a shell.
4. **Surface nets** mesh (closed, outward normals; split along the shorter diagonal).

| Trait | Definition |
|---|---|
| Height | Vertical extent along gravity (+Y) of the centres of the splats that form the surface. For a plant whose box starts at the soil surface: height above the soil. (The surface itself reads ~1 voxel taller; stored as `surface_height_cm`.) |
| Volume | Volume enclosed by the surface (divergence theorem). For thin parts it is ≈ area × grid size, so for a leafy plant it is not a plant volume. |
| Surface area | Area of the surface. A thin leaf is wrapped on both sides. |
| Convex hull volume / area | Quickhull of the surface vertices: the standard canopy volume of a plant. |
| One-sided leaf area | Surface area / 2, shown when the segment is **thin** (volume / (area × voxel) < 1.5). It includes the leaf rims, so it reads a little high. |

**Accuracy checks** (`SplatTraitsTest`, all passing):
- Analytic sphere (r 30 mm, 1.5 mm grid): area −0.2 %, volume −0.3 %.
- Closed splat shell (r 40 mm): measured as a solid; the surface lies ~1.6 mm outside the splats, so solid volumes read a few % high.
- Open-bottom splat pot (r 50 mm, 80 mm): the ground seal closes it; volume +11 %, area +7 % from the same offset.
- Flat 60 × 40 mm splat leaf: thin; one-sided area 28.5 cm² for 24 cm² (the rims add perimeter × thickness).
- Height of the splats: exact.
- Quickhull: cube, a coplanar grid and a 3,000-point sphere agree with the exact values.

**Independent PC check** (`tools/traits_check.py`: the same field in numpy, then scikit-image marching cubes and scipy ConvexHull). On the user's segments, re-labelled with the v0.5.0 rule:
- Plant (5,646 splats): height 10.14 cm, identical on both. Hull volume 1,018 vs 1,027 cm³ (−0.9 %); hull area −0.6 %.
- Surface area and volume are 6–9 % lower than marching cubes, because surface nets smooths fine detail where marching cubes adds facets. On thin test slabs both meshers come out 3–5 % under the exact area (rounded rims).
- On the phone's data: plant 10.1 cm, 31.3 cm³, 336.2 cm²; hull 1,018 cm³ / 541 cm²; one-sided leaf area ≈ 168 cm².
- Pot box: height 7.0 cm, but it measures as thin (30.7 cm³). Its wall is sparsely reconstructed (about 10 splats above 30 % opacity per 5 mm of height), so the surface has gaps and cannot be closed. Raising the box to the soil did not change that. For such a pot, use the convex hull (378 cm³).

**Files** (model run folder):
- `traits.json`: units, scale, method, grid, and per segment the traits in cm / cm² / cm³ with counts and timing.
- `traits.csv`: one row per segment, all traits.
- `traits_by_category.csv`: one row per category (segments, mean / min / max height, totals of the other traits).
- `mesh_NN_<name>.ply`: the surface, for MeshLab or CloudCompare.
- `scan.json` gets `status.measured` and a `traits` summary. Saving segments deletes the traits (they no longer match).

**Distance between two points:** the 3D viewer (Phase 3) shows the real distance between the picked points once the model is scaled.

**Segment rule change in v0.5.0:** a box now limits its segment (outlines act only inside it). In v0.4.1 an Add outline could pull in the table or background behind the box. The phone's "test_pot 1" (box + 9 outlines) had 2,106 splats reaching 50 mm below the table; with the box limiting it, it has 1,003. `segments.json` carries `rule_version: 2`. Older segment files are rewritten before measuring.

### About tab (app v0.5.2)

Home screen bottom bar: **Scans | Help | About** (`ui/AboutScreen.kt`; Help since v0.5.3). Shows:
- **App:** version and build (`BuildConfig`), and the Brush commit the training library was built from (`BuildConfig.BRUSH_COMMIT`, read from `third_party/BRUSH_COMMIT.txt` at build time).
- **Developer:** Joe Johnson, PhD, Texas A&M University, joe4robotics@gmail.com, with an "Email the developer" button.
- **Publication:** Joe Johnson, Purushottam Gyawali, and Muthukumar Bagavathiannan, "Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology of shoot and root structures in complex mixed-species systems", *Smart Agricultural Technology* (Elsevier), 2026, https://www.sciencedirect.com/science/article/pii/S2772375526008932. Shown with an "Open the article" button and a request to cite it.
- **Pipeline:** the five steps of the pipeline.
- **Data and privacy:** processing is on the phone and the app has no internet permission; storage used by scans and models.
- **Measurement notes:** scale needed; the grid affects area and volume; use the convex hull for plant volume; validate against hand measurements.
- **This device:** phone, Android version, ARCore availability, training engine status.
- **Components:** the open-source components used.

The home scan cards also show a "Traits" status chip.

### Name and icon (app v0.5.4)

The app is called **SasyaMetric** (*sasya*, Sanskrit for crop, + *metric*); it was PlantSplat up to v0.5.3. The launcher name, the titles, the About tab, the notification wake-lock tag and the comments written into PLY files use the new name. The Kotlin package, the native library and all folder and file names are unchanged. Development builds keep the package id `com.plantsplat.app`, so existing scans, models and the PC tools keep working; Play builds use `com.sasyametric.app` (v0.6.0, see below). The help videos still show PlantSplat; re-render them with `tools/video/` when needed.

Icon: one male peacock feather made of crops ("Harvest Fan"). Around the eye are heads of wheat (at the tip), rice, pearl millet, sorghum, maize, soybean and cotton. The eye's rings are wheat grains, peas, sorghum and mung beans, around a bunch of grapes. The tail is cereal leaf blades, and the shaft carries ruler ticks. It is an adaptive icon (`mipmap-anydpi-v26/ic_launcher.xml`) with foreground and background layers at five densities, and a monochrome layer for Android themed icons (the eye rings are cut out so the eye still reads). `drawable/ic_notification.xml` is a feather silhouette for the training notification. `drawable-nodpi/sasyametric_logo.png` is shown on the About tab. Source: `tools/icon/feather.py` (SVG). `python3 tools/icon/build_icon.py` rebuilds every icon file and `docs/icon/`; it needs Pillow and Playwright.

### Google Play release (app v0.6.0)

- **Package names:** `applicationId = "com.sasyametric.app"` for release builds. `androidComponents.onVariants` sets debug builds back to `com.plantsplat.app`, so the copy on the development phone keeps its scans and `tools/pull_*.sh` (`adb run-as com.plantsplat.app`) keep working. Debug builds are labelled "SasyaMetric (dev)" (`src/debug/res/values/strings.xml`). The Kotlin namespace stays `com.plantsplat.app`.
- **Signing:** release builds are signed with the upload key from `android/keystore.properties` (git-ignored; written by `tools/build_release.sh`, key in `~/.sasyametric/upload-key.jks`). Google re-signs with the app-signing key (Play App Signing).
- **`tools/build_release.sh`:** `:app:bundleRelease` → `data/release/SasyaMetric-<version>-<code>.aab`. It checks the jar signature, the package name and permissions from the merged manifest (warns on INTERNET), and that every `lib/*/*.so` in the bundle has 16 KB LOAD alignment.
- **Privacy:** `ui/Privacy.kt` holds the ARCore disclosure Google requires ("This application runs on Google Play Services for AR (ARCore), which is provided by Google and governed by the Google Privacy Policy."). It is shown on first start (`FirstRunNotice`, stored in the `sasyametric` SharedPreferences) and on the About tab. The full privacy policy (`PrivacyPolicyDialog`) must match `docs/play/privacy_policy.md`.
- **Share results:** `ScanRepository.exportResultsZip` zips the committed model folder (models, crop, scale, segments, meshes, traits tables) plus `scan.json`. The Traits screen shares it through the FileProvider, because Play (non-debuggable) builds can't be read with `adb run-as`.
- **Test APK:** build type `share` (`initWith(release)`, `applicationIdSuffix = ".test"`, `versionNameSuffix = "-test"`, upload-key signing, label "SasyaMetric (test)" from `src/share/res/values/strings.xml`). `tools/build_release.sh --apk` runs `:app:assembleShare` and checks the APK with apksigner, aapt2 (package, label, permissions), `zipalign -c -P 16` and the ELF alignment of each library. Tester instructions: `docs/play/TESTERS.md`.
- **Store material:** `docs/play/` (checklist, listing texts, graphics from `tools/play_graphics.py`, privacy policy page, Data safety answers, foreground-service declaration).

### Help tab (app v0.5.3)

`ui/HelpScreen.kt` and `ui/VideoScreen.kt`. The Help tab shows two videos built into the APK (`res/raw`), so they play without internet, like the rest of the app:

| Video | Length | File in the app | Full quality |
|---|---|---|---|
| Step-by-step tutorial (14 chapters) | 4:43 | `help_tutorial.mp4`, 24 MB | `data/video/SasyaMetric_tutorial.mp4`, 75 MB |
| SasyaMetric in 30 seconds | 0:30 | `help_promo.mp4`, 7 MB | `data/video/SasyaMetric_promo_30s.mp4`, 15 MB |

- **Cards:** poster frame (`res/drawable-nodpi/help_*_poster.jpg`), length, summary. The tutorial card has "Jump to a step" chips (Capture, Train, Crop, Scale, Segment, Traits, Export). A written quick start follows.
- **Player:** the platform `VideoView`, so no media library is added. The controls are Compose: play/pause, a seek bar, the time and Full screen. Seeks are exact: `MediaPlayer.seekTo(ms, SEEK_CLOSEST)` on the prepared player. Below the player is the chapter list; the current chapter is highlighted, and tapping a chapter jumps there.
- **Full screen:** sets `requestedOrientation` to sensor landscape and hides the system bars. The activity handles orientation changes itself (manifest `configChanges`), so playback does not restart. Back or "Exit full screen" returns to portrait.
- **App in the background:** the position is kept and the video pauses. It continues from the same place when you tap play.
- **Navigation:** the home tab is kept in `MainActivity`, so Back from a video returns to the Help tab. On Help or About, Back goes to Scans first.
- **Making the videos:** `tools/video/render.py` draws the scenes (HTML canvas + WebGL, using the real scan's splats, poses, segments and traits, plus phone screenshots from `tools/capture_screens.sh`) into `data/video/`. Then `tools/video/make_app_videos.sh` makes the app copies: H.264 High, 1080p30, CRF 26 (tutorial) / 23 (promo), no audio, keyframes forced at every chapter start, and the posters. The chapter times in `HelpVideo.TUTORIAL` must match the script's keyframe list.

## 9. SasyaARmetric: phone + Meta Quest 3S (in progress)

SasyaARmetric is a second app built from the same code. The phone still captures and trains. A Meta Quest 3 / 3S then shows the model in the room, where cropping, scaling, segmenting and two-point measuring are done with the controllers. SasyaMetric stays a separate app and is not changed by this work.

**Plan:** 1 setup and first Quest view (done, v0.1.0) · 2 phone–Quest link over local Wi-Fi (pairing code, send models, receive results) · 3 printed QR card anchor, walk around, enlarge, life size · 4 crop and scale with the controllers · 5 segment (box, brush, categories), two-point tape measure, traits, results back to the phone · 6 hand tracking, help, name and icon, test APKs for both devices.

### Step 1: modules and the first Quest view (v0.1.0)

| Gradle module | What | Package (release / debug) |
|---|---|---|
| `:app` flavor `metric` | SasyaMetric, unchanged | `com.sasyametric.app` / `com.plantsplat.app` |
| `:app` flavor `ar` | SasyaARmetric phone app (same features as SasyaMetric for now) | `com.sasyaarmetric.app` / `com.sasyaarmetric.app.dev` |
| `:core` | shared code without Android imports (package `com.plantsplat.app.core`: PLY, crop, scale, segments, traits, viewer maths) + `SplatBounds`; JVM unit tests | library |
| `:quest` | SasyaARmetric for Quest (Meta Spatial SDK 0.15.0) | `com.sasyaarmetric.quest` |

- **Flavors:** the app name and tagline come from `BuildConfig.APP_NAME` / `APP_TAGLINE` (`AppInfo.NAME`), the launcher label from `src/<flavor>[Debug|Share]/res`. `tools/build_android.sh` builds `metric` by default and `ar` with `APP=ar`. Release scripts build `metric` only, until step 6.
- **Moving the shared code:** `tools/migrate_step1_core.sh` moved `core/` (16 files and 7 tests) from `:app` to `:core` without changing package names, so no imports changed.
- **Quest app, Spatial SDK use:** only the libraries (`meta-spatial-sdk`, `-toolkit`, `-vr`, `-compose`, `-splat` from Maven Central) are used. Meta's Gradle plugin is not, because it exports Meta Spatial Editor scenes (this app has none) and targets AGP 8. The activity is an `AppSystemActivity` with `VRFeature`, `SplatFeature` (experimental API: `com.oculus.experimental.enabled`, so the app can't go on the Horizon Store until Meta makes splats stable) and `ComposeFeature`. Passthrough is on and locomotion is off: you walk around the model.
- **Scene:** one splat entity (the SDK shows one splat at a time), a stand (a 16 × 16 × 1.2 cm box whose origin is its top centre, `Grabbable` PIVOT_Y) and one grabbable Compose control panel. The splat does not use hit testing, because the SDK says splat hits are unreliable; you grab the stand instead.
- **Standing the model on the stand:** `SplatBounds` reads the PLY (opacity ≥ 0.5, 1st–99th percentile per axis). Its base point is the centre of the footprint at the lowest surface: (x̄, y_min, z̄) in model metres. Every frame, `StandMath.splatPose` puts the splat so that base point × scale, turned by stand yaw + model yaw, lands on the stand top: `position = top − R_yaw · (s · base)`, `rotation = R_yaw (· R_x(180°) if flip)`, `Scale = s` (0.25–20×). The splat is only updated when the stand or a setting changes. Unit tests check that the base stays on the stand for any yaw and scale, and that the model stays upright.
- **Open question for the first headset test:** whether the SDK's PLY loader converts from the usual 3DGS y-down frame. If it does, a y-up SasyaMetric model looks upside down, and the panel's *Flip* switch (`R_x(180°)`) fixes it. The setting is saved, and the default (`QuestActivity.DEFAULT_FLIP`) will be set from that test.
- **Models:** `plant_demo.ply` (the 23 Nov 2026 test scan: cropped, scaled to true size, 19 592 splats, 20.5 cm from table to top) is bundled in the APK as an uncompressed asset and loaded as `apk://plant_demo.ply`. You can add more `.ply` / `.spz` files to `/sdcard/Android/data/com.sasyaarmetric.quest/files/models/` with `tools/quest_push_model.sh`; they load as `file://` paths. Over 150 000 splats shows a warning, as Meta recommends.
- **Controls:** grip on the stand moves the model. The right stick changes size (×2 per second) and turns the model (60° per second). The left stick moves it up and down. A brings the panel in front of you, B brings the model in front of you, X returns it to life size. The panel has size presets (life size, 2×, 5×, 10×), turn, up and down, on the floor, room view on or off, show stand, and flip.
- **Files:** `android/quest/` (`QuestActivity`, `ControlPanel` + `QuestUi`, `ModelLibrary`, `StandMath`), `tools/build_quest.sh`, `tools/quest_push_model.sh`, setup guide `docs/quest/QUEST_SETUP.md`.

## 10. Phase 6: validation

Compare against manual measurements: height (ruler), pot diameter, leaf area (LI-COR scanner or destructive harvest) and canopy volume. Report R², RMSE and MAPE over at least 20 plants. Test repeatability with three captures of the same plant, and record the effects of device, capture duration and light.

## 11. Source layout (`android/app/src/main/java/com/plantsplat/app/`; `core/` is in `android/core/src/main/java/com/plantsplat/app/core/` since SasyaARmetric step 1)

| Package | Role |
|---|---|
| `core/` | Pure Kotlin (module `:core`, also used by the Quest app), unit-tested on the JVM: `Mat4`, `ScanRecorder` (keyframes, blur gate, coverage, point accumulator), `YuvOps`, `DatasetWriter` (COLMAP txt/bin, Nerfstudio, PLY, CSV, JSON), `SplatPly` (memory-mapped 3DGS PLY read / subset write), `SplatCrop` (crop box: default 500 mm cube, manual, optional fit), `CropPreview` (editor views, photo overlay), `SplatModel` (covariances), `OrbitCamera` + `DepthSorter` + `SplatPick` (viewer maths), `SplatScale` (references, rescale), `SplatSegments` (box and lasso segmentation), `SplatTraits`, `SplatBounds` (robust model extent) |
| `capture/` | ARCore session and GL loop (`ArCaptureController`), camera background renderer, JPEG writer, capture UI |
| `data/` | `ScanRepository`: scan folders, listing, ZIP export, trained-model folders (`models/<scan_id>/`), model crop, scale, segment categories and segments |
| `train/` | `NativeTrainer` (JNI to `libplantsplat_train.so`), `TrainProfile` (Quick/Standard/High), `TrainStatus` + `TrainingRepository` (progress flow), `TrainingService` (foreground service) |
| `viewer/` | `SplatRenderer` (OpenGL ES 3 splat renderer), `SplatViewerView` (GLSurfaceView: orbit camera, gestures, background sorting) |
| `ui/` | Home (Scans · Help · About tabs), scan detail (quality checks, `TrainCard`, pipeline status), `BoxEditing` (shared box-editor parts), `CropEditorScreen`, `ViewerScreen` (pick, mm entry, rescale), `SegmentScreen` (box and lasso segmentation), `TraitsScreen`, `AboutScreen`, `HelpScreen` + `VideoScreen` (help videos), theme |
