#!/usr/bin/env bash
# One-time setup for SasyaARmetric step 1. Safe to run more than once.
#
#  1. Moves the shared, Android-free code (package com.plantsplat.app.core, 16 files, and its 7 unit tests) out of the
#     phone app into the new :core module, so the Quest app can use the same PLY / crop / scale / trait code:
#        android/app/src/main/java/com/plantsplat/app/core/*.kt  ->  android/core/src/main/java/com/plantsplat/app/core/
#        android/app/src/test/java/com/plantsplat/app/core/*.kt  ->  android/core/src/test/java/com/plantsplat/app/core/
#     Package names do not change, so no other file needs editing.
#  2. Removes the two old label files src/debug and src/share (the labels now live per app: src/metricDebug,
#     src/metricShare, src/arDebug, src/arShare).
#
#   bash tools/migrate_step1_core.sh
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/android"

move_all() { # src dst
  local src="$1" dst="$2" f name moved=0 same=0
  [[ -d "$src" ]] || { echo "  already moved: $src"; return 0; }
  mkdir -p "$dst"
  for f in "$src"/*; do
    [[ -e "$f" ]] || continue
    name="$(basename "$f")"
    if [[ -e "$dst/$name" ]]; then
      if cmp -s "$f" "$dst/$name"; then rm "$f"; same=$((same + 1))
      else echo "  STOP: $name exists in both places and differs:"; echo "    $f"; echo "    $dst/$name"
           echo "  Keep the right one in $dst, delete the other, then run this script again."; exit 1; fi
    else
      mv "$f" "$dst/"; moved=$((moved + 1))
    fi
  done
  rmdir "$src" 2>/dev/null || { echo "  STOP: $src still has files:"; ls -la "$src"; exit 1; }
  echo "  $src -> $dst ($moved moved, $same identical copies removed)"
}

echo "Moving shared code to the :core module"
move_all app/src/main/java/com/plantsplat/app/core core/src/main/java/com/plantsplat/app/core
move_all app/src/test/java/com/plantsplat/app/core core/src/test/java/com/plantsplat/app/core
# remove the now-empty test source folders of the app
for d in app/src/test/java/com/plantsplat/app app/src/test/java/com/plantsplat app/src/test/java/com app/src/test/java app/src/test; do
  rmdir "$d" 2>/dev/null || true
done

echo "Removing the old label files"
for d in debug share; do
  f="app/src/$d/res/values/strings.xml"
  if [[ -f "$f" ]]; then
    if grep -q 'name="app_name"' "$f" && [[ "$(grep -c '<string ' "$f")" -le 1 ]]; then
      rm "$f"; rmdir -p "app/src/$d/res/values" 2>/dev/null || true; echo "  removed $f"
    else
      echo "  kept $f (it has more than the app name - check it by hand)"
    fi
  else
    echo "  already removed: $f"
  fi
done

echo "Done. Next: bash tools/build_android.sh   (SasyaMetric)   or   APP=ar bash tools/build_android.sh   (SasyaARmetric)"
echo "      and:  bash tools/build_quest.sh --install   (Quest app)"
