#!/usr/bin/env bash
# Copy SasyaMetric scans from the phone (USB debugging on, debug build installed) into ../data/scans/.
#
#   tools/pull_scans.sh                 # pull scans that are not on the PC yet (never overwrites)
#   tools/pull_scans.sh scan_20261123_101500   # pull (or re-pull) one scan
#   tools/pull_scans.sh --all           # re-pull every scan (overwrites local copies, e.g. cleaned ones)
#   tools/pull_scans.sh --list          # list scans on the phone
#
# Scans live in app-internal storage, so we use `adb exec-out run-as <pkg> tar` (works for debuggable builds
# on all Android versions, unlike /sdcard/Android/data which newer Android versions lock down).
set -euo pipefail

PKG="com.plantsplat.app"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="${ROOT}/data/scans"

# adb: PATH first, then the Android SDK that Android Studio installed.
ADB="$(command -v adb || true)"
if [[ -z "$ADB" ]]; then
  SDK_DIR="$(sed -n 's/^sdk\.dir=//p' "$ROOT/android/local.properties" 2>/dev/null)"
  for c in "${ANDROID_HOME:-}/platform-tools/adb" "${ANDROID_SDK_ROOT:-}/platform-tools/adb" \
           "${SDK_DIR:-}/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb"; do
    if [[ -x "$c" ]]; then ADB="$c"; break; fi
  done
fi
[[ -n "$ADB" ]] || { echo "adb not found (install Android SDK Platform-Tools in Android Studio's SDK Manager)"; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "No phone connected - check the USB cable and the 'Allow USB debugging' prompt"; exit 1; }

if [[ "${1:-}" == "--list" ]]; then
  "$ADB" shell run-as "$PKG" ls -1 files/scans
  exit 0
fi

mkdir -p "$DEST"
if [[ -n "${1:-}" && "${1:-}" != "--all" ]]; then
  SCANS=("$1")
else
  SCANS=()
  while IFS= read -r s; do
    s="${s%$'\r'}"
    [[ -z "$s" ]] && continue
    if [[ "${1:-}" == "--all" || ! -d "$DEST/$s" ]]; then SCANS+=("$s"); fi
  done < <("$ADB" shell run-as "$PKG" ls -1 files/scans)
fi

if (( ${#SCANS[@]} == 0 )); then
  echo "Nothing new to pull - all scans on the phone are already in $DEST (use --all to re-pull)."
  exit 0
fi

for s in "${SCANS[@]}"; do
  echo "Pulling $s -> $DEST/$s"
  "$ADB" exec-out run-as "$PKG" tar -cf - "files/scans/$s" | tar -xf - -C "$DEST" --strip-components=2
done
find "$DEST" -name "*.part" -delete
echo "Done. Verify with:  python tools/verify_scan.py data/scans/${SCANS[-1]} --overlay 6"
