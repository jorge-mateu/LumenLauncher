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

# Reboot the TV and report the launcher's boot timeline (ms since power-on).
# Usage: scripts/boot-bench.sh <device> [runs]
set -euo pipefail
dev=$1; runs=${2:-1}
for _ in $(seq "$runs"); do
  adb -s "$dev" reboot
  sleep 20
  for _ in $(seq 60); do
    adb connect "$dev" >/dev/null 2>&1 || true
    [ "$(adb -s "$dev" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 3
  done
  # Read the launcher's marks now: 25 s later this TV's log had already dropped them in 3 of 8 runs.
  marks=$(adb -s "$dev" shell logcat -d -s Lumen:I | grep -oE 'BOOT [a-z_]+=[0-9]+|snapshot_ms=[0-9]+' | sed 's/BOOT //' | awk '!seen[substr($0,1,index($0,"=")-1)]++' | tr '\n' ' ')
  sleep 25   # let the launcher finish its live check after the unlock
  boot=$(adb -s "$dev" shell "logcat -d -b events | grep -m1 boot_progress_enable_screen" | grep -oE '[0-9]+\]?$' | tr -d ']')
  # What the viewer waits for: the boot animation's end, not the launcher (drawn well before it).
  anim=$(adb -s "$dev" shell "logcat -d -b events | grep -m1 sf_stop_bootanim" | grep -oE '[0-9]+\]?$' | tr -d ']')
  echo "screen_on=$boot anim_end=$anim $marks"
done
