#!/usr/bin/env bash
# Build the SasyaARmetric Quest app (android/quest, package com.sasyaarmetric.quest) and, with --install, install and
# start it on the USB-connected Meta Quest 3 / 3S. Full log in data/build_logs/ (latest_quest.log = most recent).
#
#   bash tools/build_quest.sh              # compile + unit tests (placement maths)
#   bash tools/build_quest.sh --install    # ...and install + start on the headset
#
# First time: put the headset in developer mode and allow USB debugging (docs/quest/QUEST_SETUP.md).
# If the phone is connected too, the headset is found by its model name; or set ANDROID_SERIAL yourself.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGDIR="$ROOT/data/build_logs"
mkdir -p "$LOGDIR"
STAMP="$(date +%Y%m%d_%H%M%S)"
LOG="$LOGDIR/quest_$STAMP.log"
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
if [[ ! -f local.properties ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
  [[ -d "$SDK" ]] && echo "sdk.dir=$SDK" > local.properties
fi
SDK_DIR="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)"
ADB="adb"
command -v adb >/dev/null 2>&1 || ADB="$SDK_DIR/platform-tools/adb"

# --- find the headset among the connected devices ---
quest_serial() {
  "$ADB" devices -l 2>/dev/null | awk 'NR > 1 && $2 == "device"' | grep -iE 'quest|eureka|panther|hollywood|seacliff' | awk '{print $1}' | head -1
}

# --- why adb can't see the headset: the usual four causes, checked in order ---
diagnose_usb() {
  local devs; devs="$("$ADB" devices -l 2>/dev/null | awk 'NR > 1 && NF')"
  echo "No Quest ready for adb."
  echo "adb sees: ${devs:-nothing}"
  if echo "$devs" | grep -q 'unauthorized'; then
    echo "-> A device is 'unauthorized': put the headset on and accept 'Allow USB debugging'"
    echo "   (tick 'Always allow from this computer'). If no prompt shows, unplug and replug the cable while wearing it."
  elif echo "$devs" | grep -q 'no permissions'; then
    echo "-> Linux blocks access to the headset ('no permissions'). Add the udev rule once, then replug the cable:"
    echo "   echo 'SUBSYSTEM==\"usb\", ATTR{idVendor}==\"2833\", MODE=\"0666\", GROUP=\"plugdev\"' | sudo tee /etc/udev/rules.d/51-meta-quest.rules"
    echo "   sudo udevadm control --reload-rules && sudo udevadm trigger && $ADB kill-server"
  elif command -v lsusb >/dev/null 2>&1 && lsusb | grep -qi ' 2833:'; then
    echo "USB sees the headset: $(lsusb | grep -i ' 2833:' | head -1)"
    echo "-> ...but it offers no adb, so DEVELOPER MODE IS OFF. Meta Horizon app on the phone > headset icon >"
    echo "   your Quest 3S > Headset settings > Developer mode > on (needs a verified developer organization at"
    echo "   developers.meta.com). Then restart the headset, put it on and accept 'Allow USB debugging'."
  else
    echo "-> The PC doesn't see the headset on USB at all (lsusb shows no Meta device, vendor id 2833)."
    echo "   Wake the headset (press the power button once), and try another USB-C cable that carries data, or"
    echo "   another USB port on the PC. Check with: lsusb | grep -i 2833"
  fi
  echo "Then run again: bash tools/build_quest.sh --install   (docs/quest/QUEST_SETUP.md, section 2)"
}

{
  echo "=== SasyaARmetric Quest build $STAMP ==="
  echo "JAVA_HOME=${JAVA_HOME:-<unset>}  sdk.dir=${SDK_DIR:-MISSING}"
  echo "adb devices:"
  "$ADB" devices -l 2>&1 || echo "adb not found"
  echo
} > "$LOG" 2>&1
cat "$LOG"

chmod +x gradlew
./gradlew :quest:assembleDebug :quest:testDebugUnitTest --console=plain 2>&1 | tee -a "$LOG"
STATUS=${PIPESTATUS[0]}
APK="quest/build/outputs/apk/debug/quest-debug.apk"
if [[ $STATUS -ne 0 ]]; then
  echo "=== build failed (exit $STATUS) - log: data/build_logs/latest_quest.log ===" | tee -a "$LOG"
  cp "$LOG" "$LOGDIR/latest_quest.log"
  exit "$STATUS"
fi
echo "APK: android/$APK ($(du -h "$APK" | cut -f1))" | tee -a "$LOG"

if [[ "${1:-}" == "--install" ]]; then
  SERIAL="${ANDROID_SERIAL:-$(quest_serial)}"
  if [[ -z "$SERIAL" ]]; then
    diagnose_usb 2>&1 | tee -a "$LOG"
    cp "$LOG" "$LOGDIR/latest_quest.log"
    exit 1
  fi
  {
    echo "Installing on $SERIAL"
    "$ADB" -s "$SERIAL" install -r -t "$APK" && \
      "$ADB" -s "$SERIAL" shell am start -n com.sasyaarmetric.quest/.QuestActivity && \
      echo "Started. Put the headset on. Logs: $ADB -s $SERIAL logcat -s SasyaQuest"
  } 2>&1 | tee -a "$LOG"
  STATUS=${PIPESTATUS[0]}
fi
cp "$LOG" "$LOGDIR/latest_quest.log"
exit "$STATUS"
