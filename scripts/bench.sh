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

# Cold-start benchmark on a connected Android TV.
# Usage: scripts/bench.sh <device> <apk> [runs]   e.g. scripts/bench.sh 192.168.1.X:5555 app/build/outputs/apk/debug/app-debug.apk 5
set -euo pipefail
# FRONT=<package/.Activity> picks the app put in front first. Default: Settings. Use an opaque app
# where Settings is a translucent panel (Sony BRAVIA): the system restarts the launcher behind it.
front=${FRONT:+-n $FRONT}; front=${front:--a android.settings.SETTINGS}
dev=$1; apk=$2; runs=${3:-5}; pkg=com.lumen.launcher
# Started as the Home button starts it. A bare `am start -n` after the force-stop made a second,
# standard-type MainActivity next to the home one (Android 11), and left it on the TV.
home='-a android.intent.action.MAIN -c android.intent.category.HOME'
"$(dirname "$0")/install.sh" "$dev" "$apk" >/dev/null
adb -s "$dev" shell am start -W $home -n $pkg/.MainActivity >/dev/null; sleep 4   # discard the post-install start
rows=()
# Pass 0 is a warm-up and is not counted: the first start after an install was 1.5-3x slower.
for i in $(seq 0 "$runs"); do
  # Put another app in front first: killing the launcher while it is on screen makes the
  # system reopen a home app, and the next start would not be cold.
  adb -s "$dev" shell am start $front >/dev/null; sleep 2
  adb -s "$dev" shell am force-stop $pkg; sleep 1
  # logcat -c fails now and then on the BRAVIA; old lines left behind would be read as this run.
  cleared=; for _ in 1 2 3 4 5; do adb -s "$dev" shell logcat -c 2>/dev/null && { cleared=1; break; }; sleep 0.5; done
  [ -n "$cleared" ] || { echo "could not clear logcat"; exit 1; }
  total=$(adb -s "$dev" shell am start -W $home -n $pkg/.MainActivity | tr -d '\r' | sed -n 's/^TotalTime: //p')
  sleep 4
  adb -s "$dev" shell input keyevent 22; sleep 5   # focus the next dock app so a poster shelf loads
  log=$(adb -s "$dev" shell logcat -d -s Lumen:I AndroidRuntime:E | tr -d '\r')
  if grep -q "FATAL EXCEPTION" <<<"$log"; then echo "CRASH"; grep -A12 "FATAL EXCEPTION" <<<"$log"; exit 1; fi
  grep -q "first_ms=" <<<"$log" || { echo "NO BENCH LOG: the launcher was restarted before the measure (see FRONT)"; exit 1; }
  # Every BENCH value (first of each key) and every BOOT mark as ms since the process started.
  # tiles_drawn_ms is what a Home press costs after the system killed the launcher.
  bench=$(grep -o 'BENCH .*' <<<"$log" | sed 's/BENCH //' | tr ' ' '\n' | awk -F= '/_ms=|tiles=/ && !seen[$1]++' | tr '\n' ' ')
  boot=$(awk '/BOOT /{sub(/.*BOOT /,""); split($0,kv,"="); if(!(kv[1] in m)) m[kv[1]]=kv[2]} END{if(m["proc_start"]) for(k in m) if(k!="proc_start") printf "%s_ms=%d ", k, m[k]-m["proc_start"]}' <<<"$log")
  [ "$i" = 0 ] || rows+=("window_ms=$total $boot$bench$(grep -o 'channels=[0-9]*' <<<"$log" | head -1 || true)")
done
printf '%s\n' "${rows[@]}"
echo "--- median[min..max]"
printf '%s\n' "${rows[@]}" | tr ' ' '\n' | grep -E '_ms=|tiles=' | awk -F= '{v[$1]=v[$1]" "$2} END{for(k in v){n=split(v[k],a," ");asort(a);printf "%s=%s[%s..%s] ",k,a[int((n+1)/2)],a[1],a[n]};print ""}'
