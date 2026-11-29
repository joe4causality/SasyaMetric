#!/bin/bash
# render scenes one after another: name[:start:end:outname]
cd /home/claude/video
for item in "$@"; do
  IFS=: read -r name start end out <<< "$item"
  out=${out:-$name}
  if [[ -n "$start" ]]; then python3 render.py video $name out/$out.mp4 $start $end; else python3 render.py video $name out/$out.mp4; fi 2>&1 | grep -E "frames in|failed|pageerror|Error"
done
echo QUEUE DONE
