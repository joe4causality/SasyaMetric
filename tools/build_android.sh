#!/usr/bin/env bash
# Build a phone app from the command line and save the full log to data/build_logs/
# (latest.log is always the most recent run), so the log can be read without copy/paste.
#
#   bash tools/build_android.sh                    # SasyaMetric (dev): compile + JVM unit tests of :core
#   bash tools/build_android.sh --install          # ...and install on the USB-connected phone
#   APP=ar bash tools/build_android.sh --install   # SasyaARmetric (dev) instead (package com.sasyaarmetric.app.dev)
#
# The Quest app has its own script: tools/build_quest.sh
set -uo pipefail
APP="${APP:-metric}"
case "$APP" in
  metric) FLAVOR=Metric; LABEL="SasyaMetric (dev)" ;;
  ar)     FLAVOR=Ar;     LABEL="SasyaARmetric (dev)" ;;
  *) echo "APP must be metric or ar (got '$APP')"; exit 1 ;;
esac

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGDIR="$ROOT/data/build_logs"
mkdir -p "$LOGDIR"
STAMP="$(date +%Y%m%d_%H%M%S)"
LOG="$LOGDIR/build_$STAMP.log"
cd "$ROOT/android" || exit 1
if [[ -d app/src/main/java/com/plantsplat/app/core ]]; then
  echo "The shared code has not been moved to the :core module yet. Run once:  bash tools/migrate_step1_core.sh"
  exit 1
fi

# --- JDK 17+ for Gradle: reuse Android Studio's bundled JBR if JAVA_HOME is not set ---
if [[ -z "${JAVA_HOME:-}" ]]; then
  for j in "$HOME/android-studio/jbr" /snap/android-studio/current/jbr /opt/android-studio/jbr /usr/local/android-studio/jbr; do
    if [[ -x "$j/bin/java" ]]; then export JAVA_HOME="$j"; break; fi
  done
fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"

# --- Android SDK location (Android Studio writes local.properties itself; this covers CLI-only use) ---
if [[ ! -f local.properties ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
  [[ -d "$SDK" ]] && echo "sdk.dir=$SDK" > local.properties
fi
SDK_DIR="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)"
ADB="adb"
command -v adb >/dev/null 2>&1 || ADB="$SDK_DIR/platform-tools/adb"

{
  echo "=== $LABEL build $STAMP ==="
  echo "OS: $(uname -sr)"
  echo "JAVA_HOME=${JAVA_HOME:-<unset>}"
  "$JAVA_BIN" -version 2>&1 || echo "java NOT FOUND - install Android Studio or JDK 17+"
  echo "sdk.dir=${SDK_DIR:-MISSING (install Android Studio + SDK, or set ANDROID_HOME)}"
  if [[ -n "$SDK_DIR" ]]; then
    echo "installed platforms: $(ls "$SDK_DIR/platforms" 2>/dev/null | tr '\n' ' ')"
    echo "installed build-tools: $(ls "$SDK_DIR/build-tools" 2>/dev/null | tr '\n' ' ')"
  fi
  echo "adb devices:"
  "$ADB" devices -l 2>&1 || echo "adb not found"
  echo
} > "$LOG" 2>&1
cat "$LOG"

TASKS=(":app:assemble${FLAVOR}Debug" :core:testDebugUnitTest)
if [[ "${1:-}" == "--install" ]]; then
  TASKS+=(":app:install${FLAVOR}Debug")
  # Gradle installs on every connected device: if the Quest is plugged in too, install on the phone only
  if [[ -z "${ANDROID_SERIAL:-}" ]]; then
    PHONE="$("$ADB" devices -l 2>/dev/null | awk 'NR > 1 && $2 == "device"' | grep -viE 'quest|eureka|panther|hollywood|seacliff' | awk '{print $1}' | head -1)"
    [[ -n "$PHONE" ]] && export ANDROID_SERIAL="$PHONE" && echo "Installing on the phone $PHONE" | tee -a "$LOG"
  fi
fi

chmod +x gradlew
./gradlew "${TASKS[@]}" --console=plain 2>&1 | tee -a "$LOG"
STATUS=${PIPESTATUS[0]}

echo "=== gradle exit status: $STATUS ===" | tee -a "$LOG"
cp "$LOG" "$LOGDIR/latest.log"
if [[ $STATUS -eq 0 ]]; then
  echo "APK: android/app/build/outputs/apk/$APP/debug/app-$APP-debug.apk  ($LABEL)"
else
  echo "Build failed - log saved to data/build_logs/latest.log"
fi
exit "$STATUS"
