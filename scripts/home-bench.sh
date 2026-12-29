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

# Compare home-screen apps on the same TV without stopping them (a force-stop would also switch
# off their accessibility service). Measures what the user feels:
#   home_cpu_ms - CPU the launcher burns when you come back to it from another app (5 runs, median).
#                 am start -W TotalTime is not used: Android 10+ repeats a stale value for a task
#                 that is only brought to the front.
#   frames   - smoothness while moving with the remote (gfxinfo over 10 right + 10 left presses: the dock only moves sideways)
#   pss_mb   - memory in use afterwards
# Usage: scripts/home-bench.sh <device> <package/.Activity>   e.g. scripts/home-bench.sh 192.168.1.X:5555 com.overdevs.at4k/.MainActivity
set -euo pipefail
# FRONT=<package/.Activity> picks the app put in front first. Default: Settings. Use an opaque app
# where Settings is a translucent panel (Sony BRAVIA): the system restarts the launcher behind it.
front=${FRONT:+-n $FRONT}; front=${front:--a android.settings.SETTINGS}
dev=$1; comp=$2; pkg=${comp%%/*}
# As the Home button does: a bare `am start -n` can leave a second, standard-type instance of a home app.
home='-a android.intent.action.MAIN -c android.intent.category.HOME'
sh() { adb -s "$dev" shell "$@" | tr -d '\r'; }

cpu_ticks() { sh "cat /proc/\$(pidof $pkg)/stat" | awk '{print $14 + $15}'; } # utime+stime, 10 ms ticks
times=()
for _ in 1 2 3 4 5; do
  sh am start $front >/dev/null; sleep 2
  before=$(cpu_ticks)
  sh am start $home -n "$comp" >/dev/null 2>&1; sleep 3
  times+=($(( ($(cpu_ticks) - before) * 10 )))
done
home_ms=$(printf '%s\n' "${times[@]}" | sort -n | sed -n 3p)

sh dumpsys gfxinfo "$pkg" reset >/dev/null
sh 'for i in 1 2 3 4 5 6 7 8 9 10; do input keyevent 22; sleep 0.35; done; for i in 1 2 3 4 5 6 7 8 9 10; do input keyevent 21; sleep 0.35; done'
g=$(sh dumpsys gfxinfo "$pkg")
frames=$(grep -m1 'Total frames rendered' <<<"$g" | awk '{print $NF}')
janky=$(grep -m1 'Janky frames:' <<<"$g" | sed 's/.*Janky frames: //')
pct() { grep -m1 "$1th percentile" <<<"$g" | awk '{print $NF}'; }
pss_kb=$(sh dumpsys meminfo "$pkg" | grep -m1 -E '^ +TOTAL( PSS:)? ' | awk '{print ($2 ~ /^[0-9]+$/) ? $2 : $3}')

echo "$pkg home_cpu_ms=$home_ms (runs ${times[*]}) frames=$frames janky=$janky p50=$(pct 50) p90=$(pct 90) p99=$(pct 99) pss_mb=$((pss_kb / 1024))"
