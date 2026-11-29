#!/usr/bin/env bash
# Build the Google Play release of SasyaMetric: an Android App Bundle (.aab) signed with your upload key,
# or (--apk) a test APK to share with testers directly, outside Google Play.
#
#   bash tools/build_release.sh          # data/release/SasyaMetric-<version>-<build>.aab   (upload in Play Console)
#   bash tools/build_release.sh --apk    # data/release/SasyaMetric-<version>-<build>-test.apk (send to testers)
#
# The test APK is the same code as the Play release with its own package name (com.sasyametric.app.test) and the
# name "SasyaMetric (test)", so it never clashes with the Play version or the development build. Testers install it
# by opening the file on the phone: see docs/play/TESTERS.md (copied next to the APK). Logs in data/build_logs/.
#
# First run only: creates your upload key at ~/.sasyametric/upload-key.jks (you choose its password) and writes
# android/keystore.properties (git-ignored). BACK UP the .jks file and the password somewhere safe: every update
# must be signed with the same upload key. (With Play App Signing, Google keeps the real app-signing key; a lost
# upload key can be reset through Play Console, but that takes time.)
#
# Checks after the build: bundle signature, package name, permissions, 16 KB alignment of every native library.
set -uo pipefail
MODE=bundle
[[ "${1:-}" == "--apk" ]] && MODE=apk

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGDIR="$ROOT/data/build_logs"
OUTDIR="$ROOT/data/release"
mkdir -p "$LOGDIR" "$OUTDIR"
STAMP="$(date +%Y%m%d_%H%M%S)"
LOG="$LOGDIR/release_$STAMP.log"
cd "$ROOT/android" || exit 1
if [[ -d app/src/main/java/com/plantsplat/app/core ]]; then
  echo "The shared code has not been moved to the :core module yet. Run once:  bash tools/migrate_step1_core.sh"
  exit 1
fi

# --- JDK 17+ (Android Studio's bundled JBR if JAVA_HOME is not set) and Android SDK, as in build_android.sh ---
if [[ -z "${JAVA_HOME:-}" ]]; then
  for j in "$HOME/android-studio/jbr" /snap/android-studio/current/jbr /opt/android-studio/jbr /usr/local/android-studio/jbr; do
    if [[ -x "$j/bin/java" ]]; then export JAVA_HOME="$j"; break; fi
  done
fi
JBIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"   # Java tools such as apksigner need java on PATH
if [[ ! -f local.properties ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
  [[ -d "$SDK" ]] && echo "sdk.dir=$SDK" > local.properties
fi
SDK_DIR="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)"

# --- the native training library must be in place (built by tools/build_train_native.sh) ---
SO="app/src/main/jniLibs/arm64-v8a/libplantsplat_train.so"
[[ -f "$SO" ]] || { echo "Missing $SO - run: TARGETS=phone bash tools/build_train_native.sh"; exit 1; }

# --- upload key ---
KEYDIR="$HOME/.sasyametric"
KEYSTORE="$KEYDIR/upload-key.jks"
PROPS="$ROOT/android/keystore.properties"
if [[ ! -f "$PROPS" ]]; then
  mkdir -p "$KEYDIR" && chmod 700 "$KEYDIR"
  if [[ ! -f "$KEYSTORE" ]]; then
    echo "No upload key yet: creating $KEYSTORE"
    read -r -s -p "Choose a password for the upload key (at least 8 characters): " SM_PW; echo
    read -r -s -p "Repeat the password: " SM_PW2; echo
    if [[ "$SM_PW" != "$SM_PW2" || ${#SM_PW} -lt 8 ]]; then echo "Passwords differ or are shorter than 8 characters."; exit 1; fi
    export SM_PW
    "${JBIN}keytool" -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 \
      -validity 10000 -dname "CN=SasyaMetric upload key, O=SasyaMetric" -storepass:env SM_PW -keypass:env SM_PW \
      || { echo "keytool failed"; exit 1; }
    echo "Created $KEYSTORE  <-- back this file and its password up now."
  else
    read -r -s -p "Password of $KEYSTORE: " SM_PW; echo
    export SM_PW
    "${JBIN}keytool" -list -keystore "$KEYSTORE" -storepass:env SM_PW >/dev/null 2>&1 || { echo "Wrong password."; exit 1; }
  fi
  ( umask 077
    printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=upload\nkeyPassword=%s\n' "$KEYSTORE" "$SM_PW" "$SM_PW" > "$PROPS" )
  unset SM_PW SM_PW2
  echo "Wrote android/keystore.properties (git-ignored)."
fi

VERSION_NAME="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -1)"
VERSION_CODE="$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts | head -1)"
{
  echo "=== SasyaMetric $MODE build $STAMP: version $VERSION_NAME (build $VERSION_CODE) ==="
  echo "JAVA_HOME=${JAVA_HOME:-<unset>}  sdk.dir=${SDK_DIR:-MISSING}"
} | tee "$LOG"

chmod +x gradlew
# SasyaMetric = flavor "metric" (SasyaARmetric release builds come in step 6)
if [[ $MODE == apk ]]; then TASK=:app:assembleMetricShare; else TASK=:app:bundleMetricRelease; fi
./gradlew "$TASK" --console=plain 2>&1 | tee -a "$LOG"
STATUS=${PIPESTATUS[0]}
if [[ $STATUS -ne 0 ]]; then
  echo "=== build failed (exit $STATUS) - log: data/build_logs/latest_release.log ===" | tee -a "$LOG"
  cp "$LOG" "$LOGDIR/latest_release.log"
  exit "$STATUS"
fi

if [[ $MODE == apk ]]; then
  APK="$(ls app/build/outputs/apk/metric/share/*.apk 2>/dev/null | head -1)"
  [[ -n "$APK" ]] || { echo "APK not found in app/build/outputs/apk/metric/share/" | tee -a "$LOG"; exit 1; }
  OUT="$OUTDIR/SasyaMetric-$VERSION_NAME-$VERSION_CODE-test.apk"
  cp "$APK" "$OUT"
  cp "$ROOT/docs/play/TESTERS.md" "$OUTDIR/HOW_TO_INSTALL.md" 2>/dev/null
  BT="$(ls -d "$SDK_DIR"/build-tools/* 2>/dev/null | sort -V | tail -1)"
  FAIL=0
  {
    echo
    echo "=== checks ==="
    echo "apk: $OUT ($(du -h "$OUT" | cut -f1))"
    echo "sha256: $(sha256sum "$OUT" | cut -d' ' -f1)"
    # run apksigner's jar with the same Java as Gradle (the wrapper script needs java on PATH)
    APKSIGNER=()
    if [[ -f "$BT/lib/apksigner.jar" ]]; then APKSIGNER=("${JBIN}java" -jar "$BT/lib/apksigner.jar")
    elif [[ -x "$BT/apksigner" ]]; then APKSIGNER=("$BT/apksigner"); fi
    if (( ${#APKSIGNER[@]} )); then
      if VERIFY_OUT="$("${APKSIGNER[@]}" verify --print-certs "$OUT" 2>&1)"; then
        echo "signature: OK (upload key, SHA-256 $(echo "$VERIFY_OUT" | grep -m1 'SHA-256' | sed 's/.*: //'))"
      else
        echo "signature: NOT VALID"; echo "$VERIFY_OUT" | head -5 | sed 's/^/  /'; FAIL=1
      fi
    else
      echo "signature: apksigner not found in $BT (skipped)"
    fi
    if [[ -x "$BT/aapt2" ]]; then
      BADGING="$("$BT/aapt2" dump badging "$OUT" 2>/dev/null)"
      echo "$BADGING" | grep -m1 '^package:' | sed "s/ platformBuild.*//"
      echo "$BADGING" | grep -q "name='com.sasyametric.app.test'" || { echo "  expected package com.sasyametric.app.test"; FAIL=1; }
      echo "label: $(echo "$BADGING" | sed -n "s/^application-label:'\(.*\)'/\1/p" | head -1)"
      echo "permissions:"
      echo "$BADGING" | sed -n "s/^uses-permission: name='\([^']*\)'.*/  \1/p" | sort -u
      if echo "$BADGING" | grep -q "android.permission.INTERNET"; then
        echo "  WARNING: INTERNET permission present - the privacy policy says the app has no internet access"; FAIL=1
      fi
    fi
    if [[ -x "$BT/zipalign" ]]; then
      if "$BT/zipalign" -c -P 16 4 "$OUT" >/dev/null 2>&1; then echo "16 KB zip alignment: OK"
      else echo "16 KB zip alignment: FAILED"; FAIL=1; fi
    fi
    READELF="$(ls "$SDK_DIR"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | tail -1)"
    [[ -n "$READELF" ]] || READELF="$(command -v llvm-readelf || command -v readelf || true)"
    TMP="$(mktemp -d)"; unzip -q -o "$OUT" 'lib/*' -d "$TMP" 2>/dev/null
    for so in "$TMP"/lib/*/*.so; do
      [[ -f "$so" && -n "$READELF" ]] || continue
      if "$READELF" -lW "$so" | awk '/LOAD/ {print $NF}' | grep -qvE '^0x(4000|8000|10000)$'; then
        echo "UNALIGNED (16 KB pages): $(basename "$so")"; FAIL=1
      fi
    done
    rm -rf "$TMP"
    echo
    if [[ $FAIL -eq 0 ]]; then
      echo "Ready to share: $OUT"
      echo "Upload it to Google Drive (Share > Anyone with the link) and send testers the link together with"
      echo "data/release/HOW_TO_INSTALL.md (or the message in docs/play/TESTERS.md)."
    else
      echo "Some checks failed (see above) - fix before sharing."
    fi
  } 2>&1 | tee -a "$LOG"
  cp "$LOG" "$LOGDIR/latest_release.log"
  exit 0
fi

AAB="app/build/outputs/bundle/metricRelease/app-metric-release.aab"
OUT="$OUTDIR/SasyaMetric-$VERSION_NAME-$VERSION_CODE.aab"
cp "$AAB" "$OUT"
FAIL=0
{
  echo
  echo "=== checks ==="
  echo "bundle: $OUT ($(du -h "$OUT" | cut -f1); Play shows the real download size after upload)"

  if "${JBIN}jarsigner" -verify "$OUT" 2>&1 | grep -q "jar verified"; then
    echo "signature: OK (upload key)"
  else
    echo "signature: NOT SIGNED - check android/keystore.properties"; FAIL=1
  fi

  MANIFESTS="$(find app/build/intermediates -path '*metricRelease*' -path '*manifest*' -name AndroidManifest.xml 2>/dev/null)"
  MANIFEST="$(echo "$MANIFESTS" | grep -m1 'merged_manifest' || echo "$MANIFESTS" | head -1)"
  if [[ -n "$MANIFEST" ]]; then
    if grep -lq 'package="com.sasyametric.app"' $MANIFESTS 2>/dev/null; then
      echo "package: com.sasyametric.app"
    else
      echo "package: NOT com.sasyametric.app ($(grep -ho 'package="[^"]*"' $MANIFESTS | sort -u | tr '\n' ' '))"; FAIL=1
    fi
    echo "permissions:"
    grep -o 'uses-permission[^>]*android:name="[^"]*"' "$MANIFEST" | sed 's/.*android:name="\([^"]*\)"/  \1/' | sort -u
    if grep -q 'android.permission.INTERNET' "$MANIFEST"; then
      echo "  WARNING: INTERNET permission present - the privacy policy says the app has no internet access"; FAIL=1
    fi
  else
    echo "merged manifest not found (skipped package/permission check)"
  fi

  # every native library must be 16 KB page aligned (Google Play requirement for Android 15+ targets)
  READELF="$(ls "$SDK_DIR"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | tail -1)"
  [[ -n "$READELF" ]] || READELF="$(command -v llvm-readelf || command -v readelf || true)"
  TMP="$(mktemp -d)"
  unzip -q -o "$OUT" 'base/lib/*' -d "$TMP" 2>/dev/null
  echo "16 KB page alignment:"
  if [[ -z "$READELF" ]]; then
    echo "  readelf not found (install the NDK) - check in Android Studio: Build > Analyze APK"
  else
    for so in "$TMP"/base/lib/*/*.so; do
      [[ -f "$so" ]] || continue
      worst="$("$READELF" -lW "$so" | awk '/LOAD/ {print $NF}' | sort | head -1)"
      if "$READELF" -lW "$so" | awk '/LOAD/ {print $NF}' | grep -qvE '^0x(4000|8000|10000)$'; then
        echo "  UNALIGNED $(basename "$(dirname "$so")")/$(basename "$so") (LOAD align $worst)"; FAIL=1
      else
        echo "  ok        $(basename "$(dirname "$so")")/$(basename "$so")"
      fi
    done
  fi
  rm -rf "$TMP"
  echo
  if [[ $FAIL -eq 0 ]]; then
    echo "Ready to upload: $OUT"
    echo "Play Console > your app > Test and release > (Closed testing or Production) > Create release > upload the .aab"
  else
    echo "Some checks failed (see above) - fix before uploading."
  fi
} 2>&1 | tee -a "$LOG"
cp "$LOG" "$LOGDIR/latest_release.log"
