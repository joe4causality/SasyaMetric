#!/usr/bin/env bash
# Capture the app's screens (PNG screenshots) and a few short screen recordings (MP4) from the phone for the
# SasyaMetric videos. Walks you through the app step by step: get the screen ready on the phone, then press Enter.
#
#   tools/capture_screens.sh            # everything, in order
#   tools/capture_screens.sh 09         # start at step 09
#
# At every prompt: Enter = take it, s = skip, q = quit. Files go to data/video/screens/ (NN_name.png) and
# data/video/clips/ (NN_name.mp4). Taking a step again overwrites its file. The status bar is set to a clean demo
# state (12:00, full battery, no notifications) while capturing and restored at the end.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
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

SHOTS="$ROOT/data/video/screens"; CLIPS="$ROOT/data/video/clips"
mkdir -p "$SHOTS" "$CLIPS"
START="${1:-00}"

demo() { "$ADB" shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null 2>&1 || true; }
demo_on() {
  "$ADB" shell settings put global sysui_demo_allowed 1 >/dev/null 2>&1 || true
  demo enter
  demo clock -e hhmm 1200
  demo battery -e level 100 -e plugged false
  demo network -e wifi show -e level 4 -e mobile hide
  demo notifications -e visible false
}
demo_off() { demo exit; }
trap demo_off EXIT
demo_on

ask() { # $1 = prompt; sets REPLY
  read -r -p "$1 [Enter = take, s = skip, q = quit] " REPLY </dev/tty
  [[ "$REPLY" == "q" ]] && { echo "Stopped. Run again with a step number to continue, e.g. tools/capture_screens.sh $2"; exit 0; }
}

shot() { # NN name "what to show"
  [[ "$1" < "$START" ]] && return
  echo; echo "[$1] $3"
  ask "     Screenshot $1_$2?" "$1"
  [[ "$REPLY" == "s" ]] && return
  "$ADB" exec-out screencap -p > "$SHOTS/$1_$2.png" && echo "     saved data/video/screens/$1_$2.png"
}

clip() { # NN name "what to do" max_seconds
  [[ "$1" < "$START" ]] && return
  echo; echo "[$1] CLIP: $3"
  ask "     Start recording $1_$2 (up to $4 s; press Enter again to stop)?" "$1"
  [[ "$REPLY" == "s" ]] && return
  "$ADB" shell rm -f /sdcard/plantsplat_clip.mp4 >/dev/null 2>&1
  "$ADB" shell screenrecord --time-limit "$4" --bit-rate 16000000 /sdcard/plantsplat_clip.mp4 &
  local pid=$!
  read -r -p "     Recording... do it on the phone now, then press Enter to stop " _ </dev/tty
  "$ADB" shell pkill -INT screenrecord >/dev/null 2>&1 || true
  wait "$pid" 2>/dev/null
  sleep 1
  "$ADB" pull /sdcard/plantsplat_clip.mp4 "$CLIPS/$1_$2.mp4" >/dev/null && echo "     saved data/video/clips/$1_$2.mp4"
  "$ADB" shell rm -f /sdcard/plantsplat_clip.mp4 >/dev/null 2>&1
}

echo "SasyaMetric screen capture. Keep the phone unlocked, in portrait, with the screen timeout long enough."
echo "Use the scan that already has a model, crop, scale, segments and traits (scan_20261123_225517)."

shot 01 home           "Home screen: Scans tab with your scan list"
shot 02 about          "About tab (bottom bar), top of the page"
shot 03 about_more     "About tab scrolled down (What it does / Data and privacy)"
shot 04 capture_ready  "New scan: camera view aimed at a potted plant, focus point set by tapping the pot (do not record yet)"
clip 05 capture_walk   "Start a capture and walk slowly around the plant for 15-20 s (you can discard this scan later)" 30
shot 06 capture_rec    "During a capture (recording running, coverage guide visible) - start one again if needed"
shot 07 scan_detail    "Open the trained scan: top of the scan screen (quality + pipeline steps)"
shot 08 train_card     "Same screen scrolled to the 3D model card (model, crop, scale, segments, traits lines and buttons)"
shot 09 train_profiles "Train 3D model card showing the profiles (Quick / Standard / High) if visible, else skip"
shot 10 crop_editor    "Edit crop box: top / side / isometric views"
shot 11 crop_enlarged  "Crop editor with one view enlarged (tap a view) showing the axis frame"
clip 12 crop_edit      "Crop editor: tap a few +/- buttons so the box moves and resizes" 15
shot 13 viewer         "3D viewer · scale: the model on screen"
clip 14 viewer_orbit   "3D viewer: rotate the model slowly with one finger, pinch to zoom" 15
shot 15 viewer_picks   "Viewer with points A and B picked on the ruler and the distance in mm typed in"
shot 16 viewer_scaled  "Viewer after Apply scale (scale factor shown)"
shot 17 seg_overview   "Segment (box · lasso): the segment list"
shot 18 seg_new        "New segment dialog (category chips, Box / Lasso choice)"
shot 19 seg_box        "Editing a segment with the Box tool (views + controls)"
shot 20 seg_lasso      "Editing a segment with the Lasso tool (3D view + outline controls)"
clip 21 seg_lasso_draw "Lasso tool: tap Draw outline and trace a loop around a part (then Undo outline if you like)" 20
shot 22 traits_top     "Traits screen: By category table"
shot 23 traits_card    "Traits screen scrolled to a segment card (all trait rows)"
clip 24 traits_scroll  "Traits screen: scroll slowly from top to bottom" 12
shot 25 scan_done      "Scan screen with all pipeline steps ticked"

echo; echo "Done: $(ls "$SHOTS" | wc -l) screenshots in data/video/screens, $(ls "$CLIPS" | wc -l) clips in data/video/clips."
