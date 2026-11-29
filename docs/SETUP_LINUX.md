# Developer setup on Linux (Ryzen 9600X + RTX 5070 Ti workstation)

## 1. Android Studio and SDK

1. Install the current stable Android Studio, either `sudo snap install android-studio --classic` or the tarball from developer.android.com/studio (extract it to `~/android-studio` and run `bin/studio.sh`).
2. **SDK Manager → SDK Platforms:** install **Android 17 (API 37)**. The project compiles against API 37 because Compose 1.12 requires it.
   **SDK Tools:** Android SDK Build-Tools 36+, Platform-Tools, CMake, and **NDK (Side by side) 28.2.x** (the NDK is needed from Phase 2).
3. The JDK bundled with Android Studio (JBR 17+) is fine.

## 2. Phone

1. Use an ARCore-supported phone (check developers.google.com/ar/devices). Install or update **Google Play Services for AR** from the Play Store.
2. Settings → About phone → tap *Build number* 7× → Developer options → **USB debugging** on.
3. Connect by USB-C and accept the RSA prompt. Then `adb devices` should list the phone.
   If it shows `no permissions`, run `sudo apt install android-sdk-platform-tools-common` (udev rules), reconnect, and run `adb kill-server`.

## 3. Build and run

**Android Studio:** *Open* → select the `android/` folder (not the repo root). The first Gradle sync downloads Gradle 9.6.0, AGP 9.4.0, Kotlin 2.4.10, the Compose BOM 2026.08.00 and ARCore 1.56.0. Pick the phone in the device menu and click ▶ Run.

**Command line:**

```bash
cd ~/3D_reconstn_plant_morphological_trait_mobile_app/android
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # Android Studio writes this for you
chmod +x gradlew
./gradlew :core:testDebugUnitTest     # JVM tests: pose conventions, COLMAP/Nerfstudio export, crop/scale/traits
./gradlew :app:installMetricDebug     # build + install SasyaMetric (dev) on the phone
./gradlew :app:installArDebug         # build + install SasyaARmetric (dev) (package com.sasyaarmetric.app.dev)
adb shell am start -n com.plantsplat.app/.MainActivity
adb logcat -s ArCapture KeyframeWriter
```

**If sync fails:**
- *"Kotlin / Compose compiler version mismatch"*: set `kotlin` in `gradle/libs.versions.toml` **and** the `kotlin-gradle-plugin` classpath in `build.gradle.kts` to the version the error names.
- *"compileSdk 37 not installed"*: install API 37 in the SDK Manager.
- Android Studio may offer the AGP Upgrade Assistant. Patch upgrades (9.4.x) are safe.

## 4. Get scans onto the PC and check them

```bash
cd ~/3D_reconstn_plant_morphological_trait_mobile_app
conda create -n plantsplat python=3.12 numpy pillow -y && conda activate plantsplat
tools/pull_scans.sh --list
tools/pull_scans.sh                       # → data/scans/<scan_id>/
python tools/verify_scan.py data/scans/<scan_id> --overlay 6
```

In the overlays (`data/scans/<id>/verify/`), the red circles (projected 3D points) should sit on the image features they belong to: leaf tips, the pot rim, the mat pattern. A systematic offset or a mirror image indicates a pose-convention problem. Please report it with the overlay.

You can also share the ZIP from the scan screen in the app (Drive, Nearby Share, etc.).

## 5. Optional: check training on the desktop GPU (before Phase 2)

- **Brush (no CUDA):** download the Linux build from the Brush GitHub releases, start it, and open the scan folder (or its ZIP). Brush reads `sparse/0` + `images/` directly. The same code will run on the phone in Phase 2, so this is the best preview of on-device results.
- **Nerfstudio / gsplat (CUDA):** the RTX 5070 Ti is a Blackwell GPU (sm_120) and needs a PyTorch build for CUDA 12.8 or newer. Then run
  `ns-train splatfacto --data data/scans/<id> nerfstudio-data --orientation-method none --center-method none --auto-scale-poses False`
  which keeps ARCore's metric, gravity-aligned frame.

## 6. Phase 2 setup (Rust → Android, Brush)

```bash
bash tools/phase2_setup.sh          # Rust + Android target + cargo-ndk, NDK check, Brush source, Brush desktop
source tools/android_env.sh         # ANDROID_HOME / ANDROID_NDK_HOME / PATH for later builds
bash tools/brush_train_desktop.sh data/scans/<scan_id>     # reference training on the RTX 5070 Ti

bash tools/build_train_native.sh                            # PC CLI, phone CLI + the app's JNI library (needs the NDK)
bash tools/train_native.sh pc    data/scans/<scan_id>      # same trainer on the PC
bash tools/train_native.sh phone <scan_id>                 # ...and on the Pixel (scan already on the phone)
```

The first `build_train_native.sh` run compiles burn, cubecl and wgpu from Brush's pinned git revisions, which takes about 10–20 minutes per target. For phone runs, keep the phone plugged in with Developer options → **Stay awake** on.

### 3D viewer and rescale (Phase 3)

On the scan screen tap **3D viewer · scale**. Drag to rotate, pinch to zoom, two fingers to pan, double tap to reset. With **Pick points** on, tap point A and point B on the object, type their real distance in whole mm (10–2000), tap **Add reference**, optionally add more pairs (they are averaged), then **Apply scale**. `bash tools/pull_model.sh` copies `scale.json` and the scaled model (`*_scaled.ply`: metres, origin at the focus point, +Y up) to the PC and prints the references. If the view stays empty or shows an error, `adb logcat | grep -iE "SplatRenderer|AndroidRuntime"` shows why.

### Segmentation with boxes (Phase 4)

Scan screen → **Segment (boxes)** → **New segment**: tap a category you used before or type a new one, then fit the yellow box around the object with the −/+ controls (or *Start from: Crop box / 200 mm cube / Fit*) and tap **Done**. A splat belongs to the newest segment whose box contains it, so you can carve a smaller box out of a larger one. For a plant, put the bottom of its box at the soil surface. Apply a scale first so the segment files are in real units. `bash tools/pull_model.sh` copies `segments.json` and the `seg_*.ply` files and prints a summary.

### In-app training (Stage 2c)

```bash
TARGETS=phone bash tools/build_train_native.sh   # builds + strips libplantsplat_train.so into android/app/src/main/jniLibs/arm64-v8a/
bash tools/build_android.sh --install            # packages the library into the APK and installs it
```

Rebuild the library whenever `native/plantsplat-train` changes. Without it the app still builds, but the Train card says the trainer library is missing. On the phone, open a scan, pick a profile (Standard is the default) and tap **Train 3D model**. Allow notifications when asked: the progress notification is what keeps training visible with the screen off. To watch from the PC: `adb logcat | grep -iE "TrainingService|plantsplat|brush"` (Rust logs are tagged with their module path, e.g. `plantsplat_train::android_jni`).

After training, `bash tools/pull_model.sh` copies each finished model to `data/results/<scan_id>/app_<run>/` with its `train.json`, the training log lines, the phone's temperature state and a `summary.json` comparing it with the command-line run of the same step count. `bash tools/pull_model.sh --list` shows what is on the phone, including a run still in progress.

After training the app crops the model to a 500 × 500 × 500 mm cube around the focus point (scan screen: "Crop box …"). **Edit crop box** opens an editor (size, position, rotation, with live top/side views and photos); **Fit to object** there gives a tight box around an object standing on a surface. Models trained with an older app version get a **Crop (500 mm cube)** button. On the PC: `python tools/crop_model.py data/results/<scan>/app_<run>/splat_6000.ply --scan data/scans/<scan>` (same 500 mm cube; `--size-mm`, `--box crop_box.json`, `--fit`) writes `splat_6000_crop.ply`, `crop_box.json` and `crop_preview.jpg` (the box on photos from several sides, plus top/side views before and after).

If the setup log says *NDK not installed*, open Android Studio → SDK Manager → SDK Tools, tick **NDK (Side by side)** and **CMake**, click Apply, and run the script again. The log is `data/build_logs/phase2_setup.log`.
