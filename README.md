# SasyaMetric

**Measure potted plants in 3D with a phone, offline.** SasyaMetric is an Android app that captures a potted plant, reconstructs it as a 3D Gaussian splatting (3DGS) model **on the phone**, rescales it to true millimetres from a reference you measure, lets you segment plants or organs into categories, and reports their height, volume, surface area, convex hull and leaf area.

[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B%20(API%2030)-3DDC84?logo=android&logoColor=white)
![ARCore](https://img.shields.io/badge/ARCore-1.56-4285F4)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)
![Rust](https://img.shields.io/badge/Rust-Brush%20%2B%20wgpu-000000?logo=rust)
![Status](https://img.shields.io/badge/status-research%20software%20%C2%B7%20v0.6.1-orange)
[![Download APK](https://img.shields.io/github/v/release/joe4causality/SasyaMetric?label=download%20APK&logo=android)](https://github.com/joe4causality/SasyaMetric/releases/latest)

<img src="docs/icon/sasyametric_icon_512.png" width="112" align="right" alt="SasyaMetric icon: a peacock feather made of crops">

*Sasya* (Sanskrit: crop) + *metric*. Everything, from the camera to the trait table, runs on the phone. The app has no internet permission, and every intermediate result is an open file (COLMAP, PLY, JSON, CSV) that desktop tools in this repository can check and reproduce.

| Capture | Scale | Lasso segmentation | Traits |
|:---:|:---:|:---:|:---:|
| <img src="docs/play/graphics/phone_01_04_capture_ready.png" width="190" alt="Capture screen with the coverage ring"> | <img src="docs/play/graphics/phone_03_16_viewer_scaled.png" width="190" alt="3D viewer with two picked points on a ruler"> | <img src="docs/play/graphics/phone_04_20_seg_lasso.png" width="190" alt="Lasso segmentation in the 3D view"> | <img src="docs/play/graphics/phone_06_22_traits_top.png" width="190" alt="Trait table by category"> |

## Download

**[Download the latest APK from Releases](https://github.com/joe4causality/SasyaMetric/releases/latest)** (about 160 MB) and open it on the phone. You need Android 11 or later on an [ARCore-supported phone](https://developers.google.com/ar/devices); the app was tested on a Google Pixel 9. It installs as **SasyaMetric (test)** (package `com.sasyametric.app.test`), so it can sit next to a future Google Play version. Step-by-step installation and the file's SHA-256 checksum are in the release notes. To build the app yourself, see [Build from source](#build-from-source).

---

## Contents

- [Download](#download)
- [What it does](#what-it-does)
- [Why SasyaMetric](#why-sasyametric)
- [How it works](#how-it-works)
- [Performance on a Google Pixel 9](#performance-on-a-google-pixel-9)
- [Requirements](#requirements)
- [Build from source](#build-from-source)
- [Using the app](#using-the-app)
- [Output files](#output-files)
- [Desktop tools](#desktop-tools)
- [Repository layout](#repository-layout)
- [SasyaARmetric: phone + Meta Quest](#sasyaarmetric-phone--meta-quest)
- [Limitations and roadmap](#limitations-and-roadmap)
- [Privacy](#privacy)
- [Citing](#citing)
- [Contributing](#contributing)
- [License and third-party software](#license-and-third-party-software)
- [Contact](#contact)

## What it does

```mermaid
flowchart LR
    A["1 · Capture<br/>walk around the plant<br/>ARCore poses, ≤ 120 s"] --> B["2 · Train 3DGS<br/>Brush on the phone GPU<br/>~26 min (Standard)"]
    B --> C["3 · Crop<br/>upright box<br/>500 mm default"]
    C --> D["4 · Rescale<br/>2 picked points<br/>+ true mm (10–2000)"]
    D --> E["5 · Segment<br/>boxes & lassos<br/>reusable categories"]
    E --> F["6 · Traits<br/>height · volume · area<br/>hull · leaf area"]
```

1. **Capture with pose.** Tap the pot, then walk three loops around the plant (low, about 30°, and from above). ARCore supplies a metric, gravity-aligned pose for every frame. Sharp keyframes are kept automatically, and an on-screen ring shows which views are still missing.
2. **Train a 3DGS model on the phone.** The open-source [Brush](https://github.com/ArthurBrussee/brush) engine (Rust, wgpu/Vulkan) trains in an Android foreground service, with the screen off if you like. No structure-from-motion step is needed, because ARCore already provides the poses.
3. **Crop** the room away with an upright box, shown live in top, side and isometric views and on four photos. *Fit to object* finds a tight box.
4. **Rescale.** Pick two points on something of known size (a ruler, the pot rim), type the true distance in whole millimetres, and apply. Several references can be averaged; implausible ones are flagged.
5. **Segment.** Every segment gets a category (choose an earlier one or add a new one) and a running number ("Plant 1", "Pot 1"). Select with an upright box, lasso outlines (add / remove / keep inside), or both.
6. **Measure.** For each segment and each category: height, volume, surface area, convex hull volume and area, and one-sided leaf area for thin, leafy segments. Point-to-point distances can be measured in the 3D viewer. Results are saved as CSV and JSON, and the meshes as PLY.

A **Save 3D model** button copies the scaled model to `Download/PLY_SasyaMetric/` on the phone for use in other viewers. A built-in **Help** tab plays a 4 min 43 s tutorial and a 30 s overview offline.

## Why SasyaMetric

| | SasyaMetric | Consumer 3DGS scanners (Scaniverse, Polycam, KIRI Engine, Luma AI) | 2D phone apps (Easy Leaf Area, LeafByte) | Desktop 3DGS plant pipelines |
|---|---|---|---|---|
| Where the 3D model is computed | **On the phone** | On the phone or in the cloud | No 3D | Desktop GPU |
| Network needed | **No** | Often (cloud) | No | No |
| Metric scale | **ARCore + your own reference, checked** | Sensor scale or none | Calibration object | Scale object |
| Segmentation | **Manual 3D, reusable categories** | Scene editing | Colour thresholds | Automatic, crop-specific |
| Plant traits | **Height, volume, area, hull, leaf area per segment and category** | None | Projected leaf area | Crop-specific |
| Code | **Open source, open file formats** | Closed | Open | Research code |

- **One device does everything**: useful in greenhouses and fields with poor connectivity, for germplasm that should not leave the institution, and for groups without a GPU workstation.
- **Scale is explicit**: every trait traces back to a reference length you can justify (for example a caliper reading of the pot rim).
- **No LiDAR needed**: runs on ordinary ARCore phones, not only on a few premium models.
- **Auditable**: every step writes standard files and has a desktop counterpart that reproduces it.

## How it works

Full design notes, coordinate conventions and test results are in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md). The main logic in brief:

### 1 · Capture and poses

A frame becomes a keyframe when ARCore is tracking and the camera has moved at least 4 cm or turned 6° since the last keyframe (and at least 150 ms have passed). A blur gate keeps a frame only if the variance of its Laplacian is at least 0.55× the running mean. Coverage is tracked in 24 azimuth sectors × 3 elevation bands around the focus point. Capture stops at 120 s or 300 keyframes.

ARCore returns camera-to-world poses in OpenGL camera axes. They are written as a COLMAP model (world-to-camera, OpenCV axes) and as Nerfstudio `transforms.json`:

```math
\mathbf{T}_{c\leftarrow w}=\left(\mathbf{T}^{\mathrm{GL}}_{w\leftarrow c}\,\mathop{\mathrm{diag}}(1,-1,-1,1)\right)^{-1}
```

ARCore's feature points seed the Gaussians. Points whose mean reprojection error exceeds 10 px are dropped.

### 2 · On-device 3DGS training

`native/plantsplat-train` is a thin Rust wrapper around Brush's training pipeline, compiled for arm64 with the NDK and called through JNI (start, status as JSON, cancel). Brush is pinned to commit `d43bd1e` ([`third_party/BRUSH_COMMIT.txt`](third_party/BRUSH_COMMIT.txt)); the two local build patches are listed in [`third_party/PATCHES.md`](third_party/PATCHES.md). Growth (densification) stops at 60 % of the steps so the remaining steps refine a fixed set of Gaussians.

| Profile | Steps | Max. image size | SH degree | Max. Gaussians | Pixel 9 time |
|---|---|---|---|---|---|
| Quick | 3000 | 640 px | 1 | 100,000 | about 8–10 min (estimate) |
| **Standard (default)** | **6000** | **800 px** | **1** | **200,000** | **26 min** |
| High | 10,000 | 960 px | 3 | 350,000 | > 1.5 h (estimate; use a charger) |

The SH degree only changes view-dependent colour, not the geometry from which traits are computed. Models are saved in the standard INRIA 3DGS PLY layout, so they open in Brush, SuperSplat and other viewers.

### 3 · Cropping

The crop box is upright (ARCore's +Y is gravity), so it is defined by a centre **c**, a size **b** and a yaw θ. A Gaussian is kept when its mean lies inside the box in the box's own axes, |R(θ)ᵀ(μ − c)| ≤ b/2. The cropped file is a byte-exact subset of the trained PLY. The editor warns if the box does not contain the focus point.

### 4 · Picking and rescaling

The viewer is a custom OpenGL ES 3.0 splat renderer (EWA projection, back-to-front blending with a 16-bit counting sort). A tap casts a ray; the picked point is where the accumulated opacity of the Gaussians along the ray first reaches 0.5, so faint floaters are passed through. With one or more references k = 1…K:

```math
s=\frac{1}{K}\sum_{k=1}^{K}\frac{D_k^{\mathrm{real}}}{\lVert \mathbf{B}_k-\mathbf{A}_k\rVert},\qquad
\boldsymbol{\mu}'_i=s\,(\boldsymbol{\mu}_i-\mathbf{f}),\qquad
\log\mathbf{s}'_i=\log\mathbf{s}_i+\ln s
```

where **f** is the focus point, which becomes the origin. The app warns when *s* is outside 0.8–1.25 or references disagree by more than 3 %.

### 5 · Segmentation

A segment's selection starts as the Gaussians in its box (or empty without a box). Each lasso outline, stored with the camera it was drawn from, then adds (∪), removes (∖) or keeps only (∩) the Gaussians whose centres project inside it. Every Gaussian belongs to at most one segment, the newest one that selects it, so large segments can be carved into smaller ones. Selections are stored in the ARCore frame at full precision and stay valid when the crop or scale changes.

### 6 · Traits

On a voxel grid of spacing *h* (1.5 mm by default), each segment's opacity field is

```math
O(\mathbf{x})=1-\prod_{i}\Big(1-\alpha_i\exp\!\big(-\tfrac12(\mathbf{x}-\boldsymbol{\mu}_i)^{\top}\tilde{\boldsymbol{\Sigma}}_i^{-1}(\mathbf{x}-\boldsymbol{\mu}_i)\big)\Big),
```

with each Gaussian flattened to a disk and widened by (h/2)². Voxels with O ≥ 0.5 are inside; small fragments are dropped, closed hollows are filled, and a ground plane 3 mm above the lowest point closes the unseen base. A surface nets mesh is extracted, and

| Trait | Definition |
|---|---|
| Height (cm) | Vertical extent (+Y) of the centres of the Gaussians that form the surface |
| Volume (cm³) | Volume enclosed by the mesh (divergence theorem) |
| Surface area (cm²) | Area of the mesh |
| Convex hull volume and area | Quickhull of the mesh vertices; the usual canopy volume |
| One-sided leaf area (cm²) | Surface area / 2, reported when the segment is thin (V / (A·h) < 1.5) |

Per category, the app reports mean and range of height and totals of the other traits. Unit tests check the engine against exact shapes (an analytic sphere: area −0.2 %, volume −0.3 %).

## Performance on a Google Pixel 9

Case study: one potted plant on a table, captured indoors (Tensor G4, Mali-G715, 12 GB RAM, Android 17).

| Stage | Result |
|---|---|
| Capture | 114.9 s, 300 keyframes at 1920 × 1080, 97.2 % view coverage, median reprojection error 1.87 px |
| Training (Standard, in the app) | 26.2 min, 129,762 Gaussians, 0.78 GB memory, no thermal throttling |
| Same training on a desktop RTX 5070 Ti | 24 s, same held-out PSNR / SSIM (22.55 dB / 0.805) |
| Scale | ruler 146.66 mm in the model vs 147 mm true → *s* = 1.0023 |
| Traits, plant segment | 0.67 s on the phone: height 10.14 cm, convex hull 1018 cm³, one-sided leaf area 168 cm² |
| Independent desktop check | same height, convex hull volume within 0.9 % |

Validation against hand measurements on many plants is in progress (see [Limitations and roadmap](#limitations-and-roadmap)).

## Requirements

**Phone**
- Android 11 (API 30) or later, on the [ARCore supported devices list](https://developers.google.com/ar/devices), with Google Play Services for AR.
- A 64-bit (arm64-v8a) GPU with Vulkan for on-device training. Developed and tested on a **Google Pixel 9**; other GPU families (Adreno, Xclipse) are untested.
- About 1 GB of free space per scan and model; keep the phone charging while it trains.

**Development PC** (instructions are for Linux; macOS and Windows should work for the Android part)
- Android Studio with Android SDK **API 37**, Build-Tools 36+, Platform-Tools and **NDK 28.2** (side by side); JDK 17 (bundled with Android Studio).
- Rust (installed by `tools/phase2_setup.sh` with rustup, no sudo) and `cargo-ndk`, to build the training engine.
- Python 3 for the optional desktop tools (`pip install -r tools/requirements.txt`).
- An NVIDIA or other Vulkan GPU is optional (desktop reference training and checks).

## Build from source

```bash
git clone https://github.com/joe4causality/SasyaMetric.git
cd SasyaMetric
```

**1. Android SDK.** Follow [`docs/SETUP_LINUX.md`](docs/SETUP_LINUX.md) §1–2: install Android Studio, SDK API 37 and NDK 28.2, enable USB debugging on the phone.

**2. Training engine (Rust, once).** The app builds and runs without it, but the *Train 3D model* button needs `libplantsplat_train.so`:

```bash
bash tools/phase2_setup.sh                       # Rust + Android target + cargo-ndk, Brush source at the pinned commit
TARGETS=phone bash tools/build_train_native.sh   # → android/app/src/main/jniLibs/arm64-v8a/libplantsplat_train.so
```

The first native build compiles burn, cubecl and wgpu from Brush's pinned revisions; expect 10–20 minutes.

**3. App.** Open the `android/` folder (not the repository root) in Android Studio and press ▶ Run, or use the command line:

```bash
bash tools/build_android.sh --install            # SasyaMetric (dev): JVM unit tests + build + install
APP=ar bash tools/build_android.sh --install     # SasyaARmetric (dev), the phone half of the Quest app
cd android && ./gradlew :core:testDebugUnitTest  # unit tests only (poses, export, crop, scale, segments, traits)
```

| Build | Package | Label on the phone |
|---|---|---|
| `metricDebug` (development) | `com.plantsplat.app` | SasyaMetric (dev) |
| `metricRelease` (Google Play) | `com.sasyametric.app` | SasyaMetric |
| `metricShare` (signed test APK) | `com.sasyametric.app.test` | SasyaMetric (test) |
| `arDebug` | `com.sasyaarmetric.app.dev` | SasyaARmetric (dev) |
| Quest app (`android/quest`) | `com.sasyaarmetric.quest` | SasyaARmetric |

Development builds keep the original PlantSplat package id so the desktop scripts (`adb run-as`) work with them. Signed release builds are made by `tools/build_release.sh`, which creates your own upload key outside the repository the first time (see [`docs/play/PLAY_RELEASE.md`](docs/play/PLAY_RELEASE.md)).

## Using the app

1. **Scan.** Tap the pot on the camera view, then walk slowly around the plant in three loops (low, oblique, from above) until the ring is full or 120 s pass. Tips: [`docs/CAPTURE_PROTOCOL.md`](docs/CAPTURE_PROTOCOL.md). Put a ruler next to the pot, or measure the pot rim with calipers.
2. **Train.** Open the scan and tap **Train 3D model** (Standard). The scan screen shows automatic quality checks: keyframes, seed points, coverage and reprojection error.
3. **Crop.** Check the default 500 mm box in the top and side views; shrink it around the plant and pot.
4. **Scale.** In the 3D viewer, pick both ends of the ruler (or two points on the pot rim), type the true distance in mm, add more references if you like, and tap **Apply scale**.
5. **Segment.** Tap **New segment**, choose or add a category, and select with **Box**, **Lasso** or both. Repeat for each plant or organ.
6. **Read the traits** per segment and per category, measure distances in the viewer, and export the scan as a ZIP or save the 3D model to *Download*.

## Output files

Each scan is one folder (on the phone, and on the PC after `tools/pull_scans.sh` / `tools/pull_model.sh`):

| File | Contents |
|---|---|
| `images/frame_00000.jpg …` | Keyframes, sensor orientation |
| `sparse/0/` | COLMAP model (`cameras`, `images`, `points3D` as .txt and .bin) built from ARCore, no SfM |
| `transforms.json` | Nerfstudio format, same poses |
| `points3D.ply`, `frames.csv`, `scan.json` | Seed points (metres, +Y up), raw poses and sharpness, metadata and quality summary |
| `splat_6000.ply`, `train.json` | Trained 3DGS model (INRIA PLY layout) and training summary |
| `splat_6000_crop.ply`, `crop_box.json`, `crop_preview.jpg` | Cropped model, the box at full precision, and a preview |
| `splat_6000_crop_scaled.ply`, `scale.json` | Model in true metres, references, scale factor and 4 × 4 transform |
| `segments.json`, `seg_NN_<category>_<n>.ply` | Segment definitions (boxes and outlines with their cameras) and one PLY per segment |
| `traits.csv`, `traits_by_category.csv`, `traits.json`, `mesh_NN_<category>_<n>.ply` | Trait tables and the measured meshes (open in MeshLab or CloudCompare) |

## Desktop tools

Python and shell tools in [`tools/`](tools) reproduce or check each step on a PC (`pip install -r tools/requirements.txt`):

| Tool | Purpose |
|---|---|
| `pull_scans.sh`, `pull_model.sh` | Copy scans and in-app models from the phone (adb) |
| `verify_scan.py` | Check poses, reprojection and coverage; draw overlays |
| `clean_scan.py` | Remove NaN or outlier seed points (repairs early v0.1.0 scans) |
| `train_native.sh`, `brush_train_desktop.sh` | Train the same scan on the PC GPU or on the phone with identical settings |
| `crop_model.py` | Crop a model with a box; byte-identical to the app |
| `apply_segments.py` | Re-apply `segments.json` to a model and compare counts with the phone |
| `traits_check.py` | Independent trait implementation (marching cubes + SciPy convex hull) |
| `ply_info.py` | Summarise and compare 3DGS PLY files |
| `build_android.sh`, `build_quest.sh`, `build_release.sh`, `build_train_native.sh` | Builds (logs go to `data/build_logs/`) |
| `video/`, `icon/`, `play_graphics.py` | Help videos, app icon and Google Play graphics |
| `publish_github.sh`, `release_apk_github.sh` | Publish the source code, and the test APK as a GitHub Release |

## Repository layout

```
SasyaMetric/
├── android/                    Android Studio project (open this folder)
│   ├── core/                   pure-Kotlin shared code: PLY, crop, scale, segments, traits, dataset export (+ JVM tests)
│   ├── app/                    phone apps: flavor "metric" = SasyaMetric, flavor "ar" = SasyaARmetric
│   │   └── src/main/java/com/plantsplat/app/
│   │       ├── capture/        ARCore session, camera view, keyframe writer, coverage guide
│   │       ├── data/           scan and model storage, ZIP export, Save 3D model
│   │       ├── train/          JNI bridge, training profiles, foreground service
│   │       ├── viewer/         OpenGL ES splat renderer, picking
│   │       └── ui/             screens: scans, scan detail, crop, viewer, segments, traits, help, about
│   └── quest/                  SasyaARmetric for Meta Quest 3 / 3S (Meta Spatial SDK)
├── native/
│   ├── plantsplat-train/       Rust wrapper around Brush: JNI library + CLI
│   └── patches/                local build patch for the pinned Brush commit
├── tools/                      build scripts and desktop checking tools (see above)
├── docs/
│   ├── ARCHITECTURE.md         full design, conventions, tests and roadmap
│   ├── SETUP_LINUX.md          developer setup
│   ├── CAPTURE_PROTOCOL.md     how to capture plants
│   ├── quest/QUEST_SETUP.md    headset setup
│   └── play/                   Google Play listing, privacy policy, release checklist, testers guide
├── third_party/                BRUSH_COMMIT.txt, PATCHES.md (Brush itself is downloaded by tools/phase2_setup.sh)
└── data/                       local scans, results and logs (not in the repository; see data/README.md)
```

## SasyaARmetric: phone + Meta Quest

A companion app pairs the phone with a **Meta Quest 3 / 3S** mixed-reality headset. The phone still captures and trains; the headset shows the plant at life size or enlarged on a virtual stand in your room, where cropping, scaling, segmentation and a two-point tape measure will be done with the controllers. Segments drawn in the headset will be sent back to the phone, which computes the traits with the same `:core` code.

- **Done (step 1 of 6):** shared `:core` library; Quest app (`android/quest`, Meta Spatial SDK 0.15) that shows a true-size plant you can grab, turn and enlarge.
- **Planned:** phone–headset link over local Wi-Fi with a pairing code, a printed QR card anchor, controller crop and scale, 3D box and brush segmentation, tape measure.
- Setup: [`docs/quest/QUEST_SETUP.md`](docs/quest/QUEST_SETUP.md). The headset must be in developer mode to install the app, and the Spatial SDK's Gaussian-splat support is still experimental.

## Limitations and roadmap

- **Validation in progress.** Accuracy against ruler, caliper and leaf-area-meter measurements across species has not yet been published.
- **One phone tested** (Pixel 9). Reports from other ARCore phones are very welcome (please open an issue with `scan.json` and `train.json`).
- **Training takes about half an hour**, mostly spent on the room around the plant.
- **Fine structures** narrower than the Gaussian spacing (about 4 mm), such as petioles and awns, and smooth textureless surfaces are reconstructed poorly. The scene must stay still.
- **Manual segmentation** takes effort for many plants.

Planned: train only on the plant region, pose refinement during training, assisted segmentation (Segment Anything-style masks lifted to 3D), flat 2D Gaussians for better surfaces, organ-level traits (leaf number, length, angle), colour traits, a printed reference card for automatic scale, time series of the same plant, more devices, and per-trait uncertainty.

## Privacy

The app requests the camera and has **no internet permission**: scans, models and results never leave the phone unless you export them. Full policy: [`docs/play/privacy_policy.md`](docs/play/privacy_policy.md).

## Citing

A software paper describing SasyaMetric is in preparation. Until it is published, please cite this repository (GitHub's *Cite this repository* button uses [`CITATION.cff`](CITATION.cff)):

> Johnson, J., and M. Bagavathiannan. 2026. SasyaMetric: on-device 3D Gaussian splatting for plant phenotyping (version 0.6.1) [computer software]. https://github.com/joe4causality/SasyaMetric

Related work: Johnson, J., P. Gyawali, and M. Bagavathiannan. 2026. Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology of shoot and root structures in complex mixed-species systems. *Smart Agricultural Technology*. https://www.sciencedirect.com/science/article/pii/S2772375526008932

## Contributing

Bug reports, device test reports, and pull requests are welcome. See [`CONTRIBUTING.md`](CONTRIBUTING.md) for the development workflow, tests to run, and what not to commit.

## License and third-party software

SasyaMetric is released under the **Apache License 2.0** ([`LICENSE`](LICENSE), [`NOTICE`](NOTICE)).

It builds on, but does not include, the following projects, which keep their own licenses:

| Component | Use | License |
|---|---|---|
| [Brush](https://github.com/ArthurBrussee/brush) (Arthur Brussee and contributors) | 3DGS training engine, downloaded and pinned by `tools/phase2_setup.sh` | Apache-2.0 |
| [ARCore SDK for Android](https://developers.google.com/ar) | Camera tracking and poses (Maven) | Google's ARCore terms of service |
| [Meta Spatial SDK](https://developers.meta.com/horizon/develop/spatial-sdk) | Quest app only (Maven) | Meta's SDK license terms |
| AndroidX, Jetpack Compose, Kotlin coroutines | App framework (Maven) | Apache-2.0 |
| NumPy, Pillow, SciPy, scikit-image | Optional desktop tools (pip) | BSD-style / HPND |

## Contact

**Joe Johnson, PhD** — Department of Soil and Crop Sciences, Texas A&M University · joe4robotics@gmail.com

Questions and ideas: please open a [GitHub issue](https://github.com/joe4causality/SasyaMetric/issues).
