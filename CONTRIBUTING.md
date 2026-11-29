# Contributing to SasyaMetric

Thank you for helping. SasyaMetric is research software for plant phenotyping, so reports from real plants and real phones are as valuable as code.

## Ways to help

- **Device reports.** The app has been tested on a Google Pixel 9 only. If you run it on another ARCore phone, open an issue with the phone model, Android version, the training profile, and the scan's `scan.json` and `train.json` (no images needed).
- **Bug reports.** Use the *Bug report* issue template. Include the app version (About tab), what you did, what you expected and what happened. Logs help: `adb logcat -s ArCapture KeyframeWriter` (or the full `adb logcat` around the failure).
- **Validation data.** Comparisons of app traits with hand measurements (ruler, calipers, leaf area meter) are especially welcome.
- **Code and documentation.** See below.

## Development setup

Follow [`docs/SETUP_LINUX.md`](docs/SETUP_LINUX.md) and the *Build from source* section of the [README](README.md). In short:

```bash
bash tools/phase2_setup.sh                       # once: Rust, cargo-ndk, Brush at the pinned commit
TARGETS=phone bash tools/build_train_native.sh   # training engine for the phone
bash tools/build_android.sh --install            # tests + build + install SasyaMetric (dev)
```

## Before you open a pull request

1. **Run the unit tests:** `cd android && ./gradlew :core:testDebugUnitTest`. Add tests for new geometry or trait code.
2. **Keep `android/core` free of Android dependencies.** It is pure Kotlin so that the phone apps, the Quest app and the JVM tests share it.
3. **Keep the desktop tools in step.** If you change how the app crops, scales, segments or measures, update the matching tool in `tools/` (`crop_model.py`, `apply_segments.py`, `traits_check.py`) so results stay reproducible on a PC.
4. **File formats are an interface.** Changes to `scan.json`, `crop_box.json`, `scale.json`, `segments.json` or the trait tables must stay readable for existing scans, or bump a version field and handle old files.
5. **Style:** Kotlin official code style (`kotlin.code.style=official`); Rust `cargo fmt`; Python PEP 8.
6. **Describe the change** with the pull request template, including how you tested it (phone model, scan, numbers before and after).

## Never commit

- `android/keystore.properties`, `*.jks`, `*.keystore` (signing keys and passwords)
- `android/local.properties`, `tools/android_env.sh` (machine-specific paths)
- Anything in `data/` except `data/README.md` (scans can show people's homes; share sample data through an archive such as Zenodo instead)
- Built files: `*.apk`, `*.aab`, `*.so`, `third_party/brush/`, `target/`

The `.gitignore` already excludes these; please don't force-add them.

## Changing Brush

Brush is pinned to the commit in `third_party/BRUSH_COMMIT.txt`, and `tools/build_train_native.sh` applies the changes listed in `third_party/PATCHES.md`. To move to a newer Brush, run `BRUSH_REF=<commit> bash tools/phase2_setup.sh`, rebuild, retrain a known scan on the phone and the PC, compare PSNR and splat counts with `tools/ply_info.py`, and update both files in the same pull request.

## License

By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE), the license of this project.
