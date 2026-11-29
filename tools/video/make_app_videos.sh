#!/usr/bin/env bash
# Makes the phone copies of the help videos for the app's Help tab (android/app/src/main/res/raw).
# Input: the full-quality videos in data/video (rendered with tools/video/render.py).
# Output: help_tutorial.mp4 and help_promo.mp4 (H.264 High, 1080p30, no audio, smaller files),
#         plus the poster frames shown on the Help tab cards (res/drawable-nodpi).
# A keyframe is forced at every tutorial chapter start (HelpVideo.TUTORIAL.chapters in HelpScreen.kt),
# so jumping to a chapter is instant.
set -euo pipefail
cd "$(dirname "$0")/../.."
SRC=data/video
RAW=android/app/src/main/res/raw
IMG=android/app/src/main/res/drawable-nodpi
mkdir -p "$RAW" "$IMG"
CHAPTERS="0,12,28,44,64,86,101,122,147,166,193,224,254,268"
enc() { # in out crf keyframes
  ffmpeg -loglevel error -y -i "$1" -c:v libx264 -preset medium -tune animation -crf "$3" \
    -profile:v high -level:v 4.1 -pix_fmt yuv420p -force_key_frames "$4" -an -movflags +faststart "$2.part.mp4"
  mv "$2.part.mp4" "$2"
}
enc "$SRC/SasyaMetric_tutorial.mp4" "$RAW/help_tutorial.mp4" 26 "$CHAPTERS"
enc "$SRC/SasyaMetric_promo_30s.mp4" "$RAW/help_promo.mp4" 23 "0"
ffmpeg -loglevel error -y -ss 6 -i "$SRC/SasyaMetric_tutorial.mp4" -frames:v 1 -vf scale=960:540 -q:v 4 "$IMG/help_tutorial_poster.jpg"
ffmpeg -loglevel error -y -ss 28.5 -i "$SRC/SasyaMetric_promo_30s.mp4" -frames:v 1 -vf scale=960:540 -q:v 4 "$IMG/help_promo_poster.jpg"
ls -l "$RAW" "$IMG"
