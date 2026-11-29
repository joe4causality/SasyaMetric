#!/usr/bin/env bash
# Copy a SasyaMetric model to the Quest, for the Quest app's model list (then tap "Refresh list" on its panel).
# From step 2 on, the phone sends models over Wi-Fi; this is the USB way, handy for testing.
#
#   bash tools/quest_push_model.sh data/results/<scan>/<run>/                 # picks the scaled model in that folder
#   bash tools/quest_push_model.sh path/to/model.ply [name_on_headset]
#
# Use the *scaled* model (…_scaled.ply: metres, true size, +Y up) so "Life size" really is life size. A segment
# PLY (seg_NN_….ply) works too. Files go to /sdcard/Android/data/com.sasyaarmetric.quest/files/models/.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="${1:?usage: $0 <model.ply | run folder> [name]}"
DEST_DIR=/sdcard/Android/data/com.sasyaarmetric.quest/files/models

if [[ -d "$SRC" ]]; then
  F="$(ls -t "$SRC"/*_crop_scaled.ply "$SRC"/*_scaled.ply 2>/dev/null | head -1 || true)"
  [[ -n "$F" ]] || { echo "No *_scaled.ply in $SRC (scale the model in the app first, or name a .ply file)"; exit 1; }
  RUN="$(basename "$(cd "$SRC" && pwd)")"; SCAN="$(basename "$(cd "$SRC/.." && pwd)")"
  NAME="${2:-${SCAN#scan_}_${RUN#app_}}"
else
  F="$SRC"
  NAME="${2:-$(basename "$F" .ply)}"
fi
[[ -f "$F" ]] || { echo "Not a file: $F"; exit 1; }
case "$F" in *.ply|*.spz) ;; *) echo "Only .ply / .spz files"; exit 1 ;; esac
EXT="${F##*.}"
NAME="$(echo "$NAME" | tr -c 'A-Za-z0-9._-' '_' | sed 's/_*$//')"   # no spaces: the splat loader gets a plain path

SDK_DIR="$(sed -n 's/^sdk\.dir=//p' "$ROOT/android/local.properties" 2>/dev/null || true)"
ADB="adb"; command -v adb >/dev/null 2>&1 || ADB="$SDK_DIR/platform-tools/adb"
SERIAL="${ANDROID_SERIAL:-$("$ADB" devices -l | awk 'NR > 1 && $2 == "device"' | grep -iE 'quest|eureka|panther' | awk '{print $1}' | head -1)}"
[[ -n "$SERIAL" ]] || { echo "No Quest found by adb (see docs/quest/QUEST_SETUP.md)"; exit 1; }

python3 "$ROOT/tools/ply_info.py" "$F" 2>/dev/null | head -5 || true
"$ADB" -s "$SERIAL" shell mkdir -p "$DEST_DIR"
"$ADB" -s "$SERIAL" push "$F" "$DEST_DIR/$NAME.$EXT"
echo "On the headset as $NAME.$EXT - tap 'Refresh list' on the SasyaARmetric panel."
