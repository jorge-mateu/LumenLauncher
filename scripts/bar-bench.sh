#!/usr/bin/env bash

# Lumen Launcher
# Copyright (C) 2026 Jorge Mateu
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, version 3.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.

# Dock bar: Home pressed over another app -> the bar on screen.
# `input keyevent` skips accessibility services, so Home and Back come from a virtual HID remote
# (`hid`: the adb shell user is in the uhid group).
#   wait_ms   Home pressed -> show() begins (the key's way through the system to the service)
#   bar_ms    show(): tiles built, window added
#   first_ms  Home pressed -> the bar's first frame presented (SurfaceFlinger); its slide starts there
#   slide     frames presented in the 300 ms after that, and the longest gap between two of them
# Pass 0 is the first show (it may build the frosted background) and is not in the median.
# Usage: scripts/bar-bench.sh <device> [runs]   (launcher installed with its Back service on; FRONT= as in bench.sh)
set -euo pipefail
front=${FRONT:+-n $FRONT}; front=${front:--a android.settings.SETTINGS}
dev=$1; runs=${2:-5}
sh() { timeout 30 adb -s "$dev" shell "$@" | tr -d '\r'; } # timeout: a network adb session can hang for good
# A consumer-control HID device with two buttons: bit 0 AC Home, bit 1 AC Back.
press() {
  sh "cat > /data/local/tmp/lumen-key.json; hid /data/local/tmp/lumen-key.json" >/dev/null <<JSON
{"id":1,"command":"register","name":"Lumen bench remote","vid":6353,"pid":11328,"bus":"usb","descriptor":[5,12,9,1,161,1,21,0,37,1,117,1,149,2,10,35,2,10,36,2,129,2,117,6,149,1,129,3,192]}
{"id":1,"command":"delay","duration":2500}
{"id":1,"command":"report","report":[$1]}
{"id":1,"command":"delay","duration":80}
{"id":1,"command":"report","report":[0]}
{"id":1,"command":"delay","duration":1200}
JSON
}
sh am start $front >/dev/null 2>&1; sleep 3
rows=()
for i in $(seq 0 "$runs"); do
  sh logcat -c 2>/dev/null || true
  press 1
  line=$(sh logcat -d -s Lumen:I | grep -o 'BENCH bar_ms=.*' | tail -1 || true)
  [ -n "$line" ] || { echo "NO BAR: is the Back service on, and is the dock drawn?"; exit 1; }
  layer=$(sh dumpsys SurfaceFlinger --list | grep -E '^Lumen dock bar#[0-9]+$' | tail -1)
  frames=$(sh "dumpsys SurfaceFlinger --latency '$layer'" | KEY_AT=$(sed 's/.*key_at=//' <<<"$line") python3 -c '
import os, sys
key = int(os.environ["KEY_AT"])
rows = [l.split() for l in sys.stdin.read().splitlines()[1:]]
pres = sorted(int(r[1]) / 1e6 for r in rows if len(r) == 3 and 0 < int(r[1]) < 2**62)
pres = [p for p in pres if p >= key]
assert pres, "no frames from the bar"
slide = [p for p in pres if p <= pres[0] + 300]
gap = max((b - a for a, b in zip(slide, slide[1:])), default=0)
print(f"first_ms={pres[0] - key:.0f} slide_frames={len(slide)} slide_gap_ms={gap:.0f}")')
  row="$(sed 's/ key_at=.*//; s/BENCH //' <<<"$line") $frames"
  press 2; sleep 1
  if [ "$i" = 0 ]; then echo "first show (not counted): $row"; else rows+=("$row"); fi
done
printf '%s\n' "${rows[@]}"
echo "--- median[min..max]"
printf '%s\n' "${rows[@]}" | tr ' ' '\n' | awk -F= '{v[$1]=v[$1]" "$2} END{for(k in v){n=split(v[k],a," ");asort(a);printf "%s=%s[%s..%s] ",k,a[int((n+1)/2)],a[1],a[n]};print ""}'
