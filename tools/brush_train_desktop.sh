#!/usr/bin/env bash
# Train a SasyaMetric scan with Brush on the PC GPU (headless) - the reference for on-phone training.
#
#   bash tools/brush_train_desktop.sh data/scans/scan_20261123_225517
#   STEPS=15000 EVERY=5000 MAX_RES=1920 bash tools/brush_train_desktop.sh <scan>   # full-resolution run
#   VIEWER=1 bash tools/brush_train_desktop.sh <scan>                               # also open Brush's viewer
#
# Defaults mimic the planned phone settings (10k steps, images downscaled to 960 px).
# Output: data/results/<scan_id>/brush_desktop_<time>/  (PLY exports, train.log, gpu.csv, brush_help.txt)
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
[[ $# -ge 1 ]] || { echo "usage: $0 <scan_dir>"; exit 1; }
SCAN="$(realpath "$1")"
[[ -f "$SCAN/sparse/0/images.bin" || -f "$SCAN/sparse/0/images.txt" ]] || { echo "not a scan folder: $SCAN"; exit 1; }
ID="$(basename "$SCAN")"
STEPS="${STEPS:-10000}"
EVERY="${EVERY:-2500}"
MAX_RES="${MAX_RES:-960}"

BIN="$(cat "$ROOT/third_party/BRUSH_DESKTOP_BIN.txt" 2>/dev/null)"
[[ -x "$BIN" ]] || { echo "Brush desktop binary not found - run: bash tools/phase2_setup.sh"; exit 1; }

OUT="$ROOT/data/results/$ID/brush_desktop_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT" "$ROOT/data/build_logs"
LOG="$OUT/train.log"

# Build the command from what this Brush version actually supports.
HELP="$("$BIN" --help 2>&1)"
CMD=("$BIN")
if grep -qE '^[[:space:]]+train([[:space:]]|$)' <<<"$HELP"; then
  CMD+=(train)
  HELP="$("$BIN" train --help 2>&1)"
fi
printf '%s\n' "$HELP" > "$OUT/brush_help.txt"
CMD+=("$SCAN")
has() { grep -q -- "$1" <<<"$HELP"; }
opt() { if has "$1"; then CMD+=("$1" "$2"); else echo "note: this Brush version has no $1 option" | tee -a "$LOG"; fi; }
opt --total-steps "$STEPS"
opt --export-every "$EVERY"
opt --export-path "$OUT"
opt --max-resolution "$MAX_RES"
[[ "${VIEWER:-0}" == "1" ]] && has --with-viewer && CMD+=(--with-viewer)

{
  echo "=== Brush desktop training $(date) ==="
  echo "scan: $SCAN"
  echo "binary: $BIN"
  echo "settings: steps=$STEPS export_every=$EVERY max_res=$MAX_RES"
  echo "command: ${CMD[*]}"
} | tee -a "$LOG"

SMI_PID=""
if command -v nvidia-smi >/dev/null; then
  nvidia-smi --query-gpu=timestamp,name,utilization.gpu,memory.used,temperature.gpu,power.draw \
    --format=csv -l 5 > "$OUT/gpu.csv" 2>/dev/null &
  SMI_PID=$!
fi

START=$(date +%s)
"${CMD[@]}" 2>&1 | tee -a "$LOG"
STATUS=${PIPESTATUS[0]}
END=$(date +%s)
[[ -n "$SMI_PID" ]] && kill "$SMI_PID" 2>/dev/null

{
  echo "=== exit status $STATUS, wall time $((END - START)) s ==="
  echo "-- outputs --"
  find "$OUT" -maxdepth 2 -type f -printf '%10s  %p\n' | sort -k2
  [[ -s "$OUT/gpu.csv" ]] && { echo "-- GPU (peak memory MiB / max util %) --"; \
    awk -F', ' 'NR>1{gsub(/ MiB/,"",$4); gsub(/ %/,"",$3); if($4>m)m=$4; if($3>u)u=$3} END{print m" MiB, "u" %"}' "$OUT/gpu.csv"; }
} | tee -a "$LOG"
cp "$LOG" "$ROOT/data/build_logs/brush_desktop_latest.log"
echo "Log copied to data/build_logs/brush_desktop_latest.log"
exit "$STATUS"
