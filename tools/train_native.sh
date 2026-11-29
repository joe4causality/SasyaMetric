#!/usr/bin/env bash
# Train a scan with plantsplat-train-cli on the PC GPU or ON THE PHONE, with identical settings.
#
#   bash tools/train_native.sh pc    data/scans/scan_20261123_225517
#   bash tools/train_native.sh phone scan_20261123_225517            # scan as stored on the phone
#   STEPS=3000 bash tools/train_native.sh phone scan_20261123_225517 # quick speed test
#
# Settings (env vars): STEPS=10000 MAX_RES=960 SH=3 MAX_SPLATS=500000 GROWTH_STOP=(60% of STEPS)
#                      EVAL=10 (hold out every 10th image for PSNR; 0 = off) EXPORT_EVERY=(STEPS)
# Output: data/results/<scan_id>/<pc|phone>_<time>/  (splat_*.ply, train.jsonl, train.log, monitor.csv)
#
# Phone runs use the SasyaMetric debug app's own sandbox (adb run-as), i.e. the same permissions and GPU access as
# the real app, on the scan that is already on the phone. Keep the phone plugged in and the screen on
# (Developer options -> Stay awake).
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PKG="com.plantsplat.app"
[[ $# -ge 2 ]] || { echo "usage: $0 pc|phone <scan_dir_or_id>"; exit 1; }
WHERE="$1"
ID="$(basename "$2")"
STEPS="${STEPS:-10000}"
MAX_RES="${MAX_RES:-960}"
SH="${SH:-3}"
MAX_SPLATS="${MAX_SPLATS:-500000}"
EVAL="${EVAL:-10}"
RUN="${WHERE}_$(date +%Y%m%d_%H%M%S)"
# cubecl cannot open its autotune cache DB inside the app sandbox (harmless: falls back to memory) - hide that noise.
LOGF="${RUST_LOG:-info,cubecl_environment::persistence=error}"
OUT="$ROOT/data/results/$ID/$RUN"
mkdir -p "$OUT" "$ROOT/data/build_logs"
LOG="$OUT/train.log"

ARGS=(--steps "$STEPS" --max-res "$MAX_RES" --sh "$SH" --max-splats "$MAX_SPLATS")
[[ -n "${GROWTH_STOP:-}" ]] && ARGS+=(--growth-stop "$GROWTH_STOP")
[[ -n "${EXPORT_EVERY:-}" ]] && ARGS+=(--export-every "$EXPORT_EVERY")
[[ "$EVAL" != "0" ]] && ARGS+=(--eval-split-every "$EVAL" --eval-every "$(( STEPS / 5 > 0 ? STEPS / 5 : 1 ))")

echo "=== plantsplat-train on $WHERE | scan $ID | $(date) ===" | tee "$LOG"
echo "settings: ${ARGS[*]}" | tee -a "$LOG"

if [[ "$WHERE" == "pc" ]]; then
  BIN="$ROOT/third_party/bin/plantsplat-train-cli-x86_64"
  [[ -x "$BIN" ]] || { echo "missing $BIN - run: TARGETS=pc bash tools/build_train_native.sh"; exit 1; }
  SCAN="$(realpath "$2")"
  MON_PID=""
  if command -v nvidia-smi >/dev/null; then
    nvidia-smi --query-gpu=timestamp,utilization.gpu,memory.used,temperature.gpu,power.draw --format=csv -l 5 \
      > "$OUT/monitor.csv" 2>/dev/null & MON_PID=$!
  fi
  RUST_LOG="$LOGF" "$BIN" "$SCAN" "${ARGS[@]}" --out "$OUT" 2> >(tee -a "$LOG" >&2) | tee "$OUT/train.jsonl"
  STATUS=${PIPESTATUS[0]}
  [[ -n "$MON_PID" ]] && kill "$MON_PID" 2>/dev/null

elif [[ "$WHERE" == "phone" ]]; then
  BIN="$ROOT/third_party/bin/plantsplat-train-cli-arm64"
  [[ -f "$BIN" ]] || { echo "missing $BIN - run: TARGETS=phone bash tools/build_train_native.sh"; exit 1; }
  ADB="$(command -v adb || true)"
  [[ -z "$ADB" && -x "$HOME/Android/Sdk/platform-tools/adb" ]] && ADB="$HOME/Android/Sdk/platform-tools/adb"
  [[ -n "$ADB" ]] || { echo "adb not found"; exit 1; }
  "$ADB" get-state >/dev/null 2>&1 || { echo "No phone connected"; exit 1; }
  APPDIR="$("$ADB" shell run-as "$PKG" pwd | tr -d '\r')"
  [[ -n "$APPDIR" ]] || { echo "run-as $PKG failed - is the SasyaMetric debug build installed?"; exit 1; }
  "$ADB" shell run-as "$PKG" ls "files/scans/$ID/sparse/0" >/dev/null 2>&1 \
    || { echo "scan $ID not found on the phone (bash tools/pull_scans.sh --list)"; exit 1; }
  echo "device: $("$ADB" shell getprop ro.product.model | tr -d '\r'), Android $("$ADB" shell getprop ro.build.version.release | tr -d '\r')" | tee -a "$LOG"

  # Install the binary inside the app sandbox (same SELinux domain and GPU access as the app).
  "$ADB" push "$BIN" /data/local/tmp/plantsplat-train-cli >/dev/null
  "$ADB" shell chmod 755 /data/local/tmp/plantsplat-train-cli
  "$ADB" shell "run-as $PKG sh -c 'mkdir -p files/bin && cp /data/local/tmp/plantsplat-train-cli files/bin/ && chmod 700 files/bin/plantsplat-train-cli'" \
    || { echo "could not copy the trainer into the app sandbox"; exit 1; }

  # Monitor: battery temperature (0.1 degC), thermal status, trainer memory (RSS kB), every 10 s.
  ( echo "time,battery_temp_c,thermal_status,trainer_rss_kb" > "$OUT/monitor.csv"
    while true; do
      T="$("$ADB" shell cat /sys/class/power_supply/battery/temp 2>/dev/null | tr -d '\r')"
      S="$("$ADB" shell dumpsys thermalservice 2>/dev/null | grep -m1 'Thermal Status' | grep -oE '[0-9]+' | head -1)"
      R="$("$ADB" shell ps -A -o RSS,NAME 2>/dev/null | grep plantsplat-train | awk '{print $1}' | head -1 | tr -d '\r')"
      echo "$(date +%H:%M:%S),$(awk -v t="${T:-0}" 'BEGIN{print t/10}'),${S:-},${R:-}" >> "$OUT/monitor.csv"
      sleep 10
    done ) & MON_PID=$!

  REMOTE_OUT="$APPDIR/files/results/$ID/$RUN"
  "$ADB" shell "run-as $PKG env RUST_LOG=$LOGF files/bin/plantsplat-train-cli $APPDIR/files/scans/$ID ${ARGS[*]} --out $REMOTE_OUT" \
    2> >(tee -a "$LOG" >&2) | tr -d '\r' | tee "$OUT/train.jsonl"
  STATUS=${PIPESTATUS[0]}
  kill "$MON_PID" 2>/dev/null

  echo "pulling results from the phone..." | tee -a "$LOG"
  "$ADB" exec-out run-as "$PKG" tar -cf - "files/results/$ID/$RUN" | tar -xf - -C "$OUT" --strip-components=4
else
  echo "first argument must be pc or phone"; exit 1
fi

{
  echo "=== exit status $STATUS ==="
  grep '"event":"done"\|"event":"error"' "$OUT/train.jsonl" | tail -1
  find "$OUT" -maxdepth 1 -type f -printf '%10s  %f\n' | sort -k2
} | tee -a "$LOG"
cp "$LOG" "$ROOT/data/build_logs/train_${WHERE}_latest.log"
cp "$OUT/train.jsonl" "$ROOT/data/build_logs/train_${WHERE}_latest.jsonl" 2>/dev/null
exit "$STATUS"
