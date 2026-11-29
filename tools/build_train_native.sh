#!/usr/bin/env bash
# Build plantsplat-train-cli (Brush-based 3DGS trainer, native/plantsplat-train) for the PC and the phone.
#
#   bash tools/build_train_native.sh              # PC (x86_64) + phone (arm64-v8a)
#   TARGETS=pc bash tools/build_train_native.sh   # only PC      (TARGETS=phone: only phone)
#
# Outputs: third_party/bin/plantsplat-train-cli-x86_64, third_party/bin/plantsplat-train-cli-arm64
#          android/app/src/main/jniLibs/arm64-v8a/libplantsplat_train.so (packaged into the app by build_android.sh)
# Log:     data/build_logs/native_build.log
# The first build compiles burn / cubecl / wgpu from Brush's pinned git revisions: expect 10-20 min per target.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$ROOT/data/build_logs" "$ROOT/third_party/bin"
LOG="$ROOT/data/build_logs/native_build.log"
exec > >(tee "$LOG") 2>&1
TARGETS="${TARGETS:-pc phone}"
B="$ROOT/third_party/brush"
STATUS=0
echo "=== plantsplat-train native build $(date) | targets: $TARGETS ==="
[[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"
command -v cargo >/dev/null || { echo "cargo not found - run tools/phase2_setup.sh first"; exit 1; }
[[ -f "$B/Cargo.toml" ]] || { echo "Brush source missing - run tools/phase2_setup.sh first"; exit 1; }
echo "Brush: $(cat "$ROOT/third_party/BRUSH_COMMIT.txt" 2>/dev/null)"
rustc --version

# 1. Copy our crate into Brush's workspace (so Brush's [patch] pins and Cargo.lock apply) and register it.
DEST="$B/apps/plantsplat-train"
rm -rf "$DEST"
mkdir -p "$DEST"
cp -r "$ROOT/native/plantsplat-train/." "$DEST/"
if ! grep -q '"apps/plantsplat-train"' "$B/Cargo.toml"; then
  sed -i 's|^members = \[|members = [\n    "apps/plantsplat-train",|' "$B/Cargo.toml"
  echo "registered apps/plantsplat-train as a Brush workspace member"
fi
grep -q '"apps/plantsplat-train"' "$B/Cargo.toml" || { echo "ERROR: could not register workspace member"; exit 1; }

# 1b. Local build patches to the pinned Brush commit (see third_party/PATCHES.md).
#     rrfd's Android file picker targets the jni 0.21 API but declares jni 0.22 -> replace with a stub (unused by us).
RRFD_ANDROID="$B/crates/rrfd/src/android.rs"
if [[ -f "$RRFD_ANDROID" ]] && ! grep -q "PLANTSPLAT-PATCH" "$RRFD_ANDROID"; then
  cp "$RRFD_ANDROID" "$RRFD_ANDROID.orig"
  cp "$ROOT/native/patches/rrfd_android_stub.rs" "$RRFD_ANDROID"
  echo "patched crates/rrfd/src/android.rs -> file-picker stub (original: android.rs.orig)"
fi

# 2. PC build (x86_64 Linux, Vulkan via wgpu)
if [[ " $TARGETS " == *" pc "* ]]; then
  echo; echo "=== PC build (x86_64) ==="
  if (cd "$B" && cargo build --release -p plantsplat-train --bin plantsplat-train-cli); then
    cp "$B/target/release/plantsplat-train-cli" "$ROOT/third_party/bin/plantsplat-train-cli-x86_64"
    echo "OK -> third_party/bin/plantsplat-train-cli-x86_64"
  else
    echo "PC BUILD FAILED"; STATUS=1
  fi
fi

# 3. Phone build (aarch64 Android via cargo-ndk)
if [[ " $TARGETS " == *" phone "* ]]; then
  echo; echo "=== Phone build (arm64-v8a) ==="
  SDK="$(sed -n 's/^sdk\.dir=//p' "$ROOT/android/local.properties" 2>/dev/null)"
  SDK="${SDK:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/*/ 2>/dev/null | sort -V | tail -1)"
  if [[ -z "$NDK" ]]; then
    echo "ERROR: Android NDK not found in $SDK/ndk."
    echo "       Android Studio -> SDK Manager -> SDK Tools -> tick 'NDK (Side by side)' -> Apply, then re-run."
    STATUS=1
  else
    export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK" ANDROID_NDK_HOME="${NDK%/}"
    echo "NDK: $ANDROID_NDK_HOME"
    rustup target add aarch64-linux-android >/dev/null 2>&1
    PLATFORM_ARGS=()
    cargo ndk --help 2>&1 | grep -q -- '--platform' && PLATFORM_ARGS=(--platform 30)
    # Builds both the CLI (adb tests) and libplantsplat_train.so (JNI library loaded by the app).
    if (cd "$B" && cargo ndk -t arm64-v8a "${PLATFORM_ARGS[@]}" build --release -p plantsplat-train); then
      OUTD="$B/target/aarch64-linux-android/release"
      JNI_DIR="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
      mkdir -p "$JNI_DIR"
      STRIP="$(ls "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip 2>/dev/null | head -1)"
      if [[ -n "$STRIP" ]]; then
        "$STRIP" --strip-unneeded -o "$ROOT/third_party/bin/plantsplat-train-cli-arm64" "$OUTD/plantsplat-train-cli"
        "$STRIP" --strip-unneeded -o "$JNI_DIR/libplantsplat_train.so" "$OUTD/libplantsplat_train.so"
      else
        echo "warning: llvm-strip not found in the NDK - copying unstripped binaries"
        cp "$OUTD/plantsplat-train-cli" "$ROOT/third_party/bin/plantsplat-train-cli-arm64"
        cp "$OUTD/libplantsplat_train.so" "$JNI_DIR/libplantsplat_train.so"
      fi
      echo "OK -> third_party/bin/plantsplat-train-cli-arm64 ($(du -h "$ROOT/third_party/bin/plantsplat-train-cli-arm64" | cut -f1))"
      echo "OK -> android/app/src/main/jniLibs/arm64-v8a/libplantsplat_train.so ($(du -h "$JNI_DIR/libplantsplat_train.so" | cut -f1))"
      echo "   next: bash tools/build_android.sh --install   (packages the library into the app)"
    else
      echo "PHONE BUILD FAILED"; STATUS=1
    fi
  fi
fi

echo; echo "=== build exit status: $STATUS ==="
ls -la "$ROOT/third_party/bin" 2>/dev/null
exit "$STATUS"
