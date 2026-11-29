#!/usr/bin/env bash
# Copy 3D models trained IN THE APP from the phone to data/results/<scan_id>/app_<run>/ and summarise them.
#
#   tools/pull_model.sh                         # every scan that has a trained model on the phone
#   tools/pull_model.sh scan_20261123_225517    # one scan
#   tools/pull_model.sh --list                  # what is on the phone (models + training state)
#
# Each pulled folder gets: splat_<steps>.ply, train.json (profile, time, splats, device), scan_phone.json (the
# phone's scan.json), app_logcat.txt (training log lines), phone_state.txt (battery temperature, thermal status),
# summary.json from tools/ply_info.py (compared with the newest command-line phone run of the same step count,
# if there is one), and - if the app cropped the model - <model>_crop.ply + crop_box.json; after scaling,
# segmenting and measuring also <model>_crop_scaled.ply + scale.json, seg_*.ply + segments.json and
# traits.csv + traits.json + mesh_*.ply.
set -euo pipefail

PKG="com.plantsplat.app"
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
PY="$(command -v python3 || command -v python || true)"

on_phone() { "$ADB" shell run-as "$PKG" "$@" 2>/dev/null | tr -d '\r'; }

training_log() {
  # Training lines from the phone's log buffer (Kotlin service + Rust trainer).
  # Match on the log TAG only (Kotlin: TrainingService; Rust: module paths such as plantsplat_train::android_jni),
  # not on message text, which would also catch system lines that mention the package name.
  "$ADB" logcat -d -v time 2>/dev/null | tr -d '\r' \
    | grep -E ' [VDIWEF]/(TrainingService|plantsplat_train[^ (]*|brush[a-z_]*(::[^ (]*)?|cubecl[^ (]*|wgpu[^ (]*) *\(' || true
}

if [[ "${1:-}" == "--list" ]]; then
  echo "Trained models on the phone:"
  for s in $(on_phone ls -1 files/models); do
    for r in $(on_phone ls -1 "files/models/$s"); do
      if [[ -n "$(on_phone ls "files/models/$s/$r/train.json")" ]]; then
        echo "  $s/$r: $(on_phone cat "files/models/$s/$r/train.json" | tr -d '\n ' | cut -c1-200)"
      else
        echo "  $s/$r: no train.json - training still running, or it was interrupted"
      fi
    done
  done
  echo; echo "Last training log lines:"; training_log | tail -n 5
  exit 0
fi

if [[ -n "${1:-}" ]]; then SCANS=("$1"); else mapfile -t SCANS < <(on_phone ls -1 files/models); fi
if (( ${#SCANS[@]} == 0 )) || [[ -z "${SCANS[0]}" ]]; then
  echo "No trained models on the phone yet."
  echo "Last training log lines:"; training_log | tail -n 15
  exit 0
fi

LAST=""
for s in "${SCANS[@]}"; do
  RES="$ROOT/data/results/$s"
  mkdir -p "$RES"
  TMP="$(mktemp -d "$RES/.pull_XXXXXX")"
  "$ADB" exec-out run-as "$PKG" tar -cf - "files/models/$s" | tar -xf - -C "$TMP"
  found=0
  for run in "$TMP/files/models/$s"/run_*; do
    [[ -d "$run" ]] || continue
    name="$(basename "$run")"
    if [[ ! -f "$run/train.json" ]]; then
      echo "$s/$name: no train.json - still training or interrupted; skipped"
      continue
    fi
    DEST="$RES/app_${name#run_}"
    mkdir -p "$DEST"
    # segment, mesh and trait files are replaced as a set (segments can be deleted or renamed on the phone)
    rm -f "$DEST"/seg_*.ply "$DEST"/mesh_*.ply "$DEST"/traits.json "$DEST"/traits.csv "$DEST"/traits_by_category.csv
    cp -a "$run"/. "$DEST"/
    on_phone cat "files/scans/$s/scan.json" > "$DEST/scan_phone.json" || true
    training_log > "$DEST/app_logcat.txt"
    {
      echo "pulled: $(date -Iseconds)"
      "$ADB" shell dumpsys battery 2>/dev/null | tr -d '\r' | grep -E "temperature|level|AC powered|USB powered" || true
      "$ADB" shell dumpsys thermalservice 2>/dev/null | tr -d '\r' | grep -m1 "Thermal Status" || true
    } > "$DEST/phone_state.txt"
    echo "Pulled $s/$name -> data/results/$s/$(basename "$DEST")"
    echo "  train.json: $(tr -d '\n ' < "$DEST/train.json" | cut -c1-300)"
    found=1; LAST="$DEST"

    MODEL_FILE="$(sed -n 's/.*"model_file": *"\([^"]*\)".*/\1/p' "$DEST/train.json" | head -1)"
    PLY="$DEST/$MODEL_FILE"; [[ -n "$MODEL_FILE" && -f "$PLY" ]] || PLY=""
    if [[ -n "$PLY" && -n "$PY" ]]; then
      ARGS=("$PLY" --json "$DEST/summary.json")
      [[ -f "$ROOT/data/scans/$s/scan.json" ]] && ARGS+=(--scan "$ROOT/data/scans/$s")
      REF="$(ls -t "$RES"/phone_*/"$(basename "$PLY")" 2>/dev/null | head -1 || true)"
      [[ -n "$REF" ]] && ARGS+=(--ref "$REF")
      "$PY" "$ROOT/tools/ply_info.py" "${ARGS[@]}" || echo "  (ply_info.py failed - is numpy installed? pip install -r tools/requirements.txt)"
    fi
    if [[ -f "$DEST/crop_box.json" && -n "$PY" ]]; then
      "$PY" - "$DEST/crop_box.json" << 'PYEOF'
import json, sys
c = json.load(open(sys.argv[1])); s = c["box"]["size"]
print(f"  crop ({c.get('source', '?')}, made on the phone): {c['splats_in_box']:,} of {c['splats_total']:,} splats kept -> {c['cropped_model']}; "
      f"box {s[0]*100:.1f} x {s[2]*100:.1f} cm, {s[1]*100:.1f} cm tall, yaw {c['box']['yaw_deg']} deg")
for w in c.get("warnings", []):
    print("  WARNING:", w)
PYEOF
    elif [[ -n "$PLY" && -n "$PY" && -f "$ROOT/data/scans/$s/scan.json" ]]; then
      echo "  (no crop on the phone yet - preview one on the PC with: python tools/crop_model.py $PLY --scan data/scans/$s)"
    fi
    if [[ -f "$DEST/scale.json" && -n "$PY" ]]; then
      "$PY" - "$DEST/scale.json" << 'PYEOF'
import json, sys
c = json.load(open(sys.argv[1]))
print(f"  scale (made on the phone): x{c['scale']:.4f} from {len(c['references'])} reference(s), "
      f"spread {c['spread_percent']:.1f} % -> {c['scaled_model']} (metres, origin = focus point, +Y up)")
for r in c["references"]:
    print(f"    {r['model_mm']:.1f} mm in the model -> {r['real_mm']} mm real (x{r['scale']:.4f})")
for w in c.get("warnings", []):
    print("  WARNING:", w)
PYEOF
    fi
    if [[ -f "$DEST/segments.json" && -n "$PY" ]]; then
      "$PY" - "$DEST/segments.json" << 'PYEOF'
import json, sys
c = json.load(open(sys.argv[1]))
k = c.get("scale") or 1.0
print(f"  segments (made on the phone): {len(c['segments'])}; {c['splats_assigned']:,} of {c['splats_total']:,} splats assigned; "
      f"files: {c['files_frame']}")
for s in c["segments"]:
    how = []
    if s.get("box"):
        b = s["box"]["size"]
        how.append(f"box {b[0]*1000*k:.0f} x {b[2]*1000*k:.0f} x {b[1]*1000*k:.0f} mm")
    if s.get("lasso"):
        how.append("outlines: " + ", ".join(o["mode"] for o in s["lasso"]))
    print(f"    {s['name']}: {s['splats']:,} splats ({s['opaque_splats']:,} opaque) -> {s['file']}; " + "; ".join(how))
PYEOF
    fi
    if [[ -f "$DEST/traits.json" && -n "$PY" ]]; then
      "$PY" - "$DEST/traits.json" << 'PYEOF'
import json, sys
c = json.load(open(sys.argv[1]))
print(f"  traits (measured on the phone, {c['voxel_mm']} mm grid{'' if c.get('scaled') else ', NOT SCALED: model units'}): "
      f"traits.csv, traits_by_category.csv, traits.json, mesh_*.ply")
for s in c["segments"]:
    hull = f"; hull {s['hull_volume_cm3']:,.1f} cm3, {s['hull_area_cm2']:,.1f} cm2" if s.get("hull_volume_cm3") is not None else ""
    thin = " (thin: leaves)" if s.get("thin") else ""
    print(f"    {s['name']}: height {s['height_cm']:.1f} cm, volume {s['volume_cm3']:,.1f} cm3, "
          f"surface area {s['surface_area_cm2']:,.1f} cm2{hull}; one-sided leaf area "
          f"{s['leaf_area_one_side_cm2']:,.1f} cm2{thin}")
for g in c.get("categories", []):
    rng = f" (range {g['height_min_cm']:.1f}-{g['height_max_cm']:.1f})" if g["segments"] > 1 else ""
    print(f"    category {g['category']} ({g['segments']} segment{'s' if g['segments'] > 1 else ''}): "
          f"mean height {g['height_mean_cm']:.1f} cm{rng}; totals: volume {g['volume_total_cm3']:,.1f} cm3, "
          f"surface area {g['surface_area_total_cm2']:,.1f} cm2, hull {g['hull_volume_total_cm3']:,.1f} cm3 / "
          f"{g['hull_area_total_cm2']:,.1f} cm2, one-sided leaf area {g['leaf_area_one_side_total_cm2']:,.1f} cm2")
print("  check on the PC: python3 tools/traits_check.py <this folder> --traits")
PYEOF
    fi
  done
  [[ -n "$TMP" && -d "$TMP" ]] && rm -rf "$TMP"
  (( found )) || echo "$s: no finished model on the phone"
done
[[ -n "$LAST" ]] && echo && echo "Open the model in Brush or https://superspl.at/editor to look at it: $LAST"
