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

# How smoothly focus moves, as the screen shows it: the times SurfaceFlinger presented the
# launcher's frames while the remote moves 6 right and 6 left. `dumpsys gfxinfo` is not enough:
# it calls a frame janky past 16.7 ms, and on a 50 Hz panel every frame takes about 20.
#   gap_ms    median frame-to-frame gap within an animation: the panel's real refresh when no
#             frame is dropped (20.0 on the BRAVIA: it runs at 50 Hz though SurfaceFlinger says 60)
#   dropped   share of those gaps longer than 1.5 x the median: a refresh with no new frame
# Usage: scripts/fluid-bench.sh <device> [rounds]   (the launcher must be on screen)
set -euo pipefail
dev=$1; rounds=${2:-3}
# The buffer layer's name ends in #0 or #1 (Android 11 keeps #0 for a second activity record).
layer=$(adb -s "$dev" shell dumpsys SurfaceFlinger --list | tr -d '\r' | grep -E '^com\.lumen\.launcher/com\.lumen\.launcher\.MainActivity#[0-9]+$' | tail -1)
for _ in $(seq "$rounds"); do
  adb -s "$dev" shell "dumpsys SurfaceFlinger --latency-clear '$layer'; for i in 1 2 3 4 5 6; do input keyevent 22; sleep 0.5; done; for i in 1 2 3 4 5 6; do input keyevent 21; sleep 0.5; done; dumpsys SurfaceFlinger --latency '$layer'" | tr -d '\r' | python3 -c '
import statistics, sys
rows = [l.split() for l in sys.stdin.read().splitlines()[1:]]
pres = sorted(int(r[1]) for r in rows if len(r) == 3 and 0 < int(r[1]) < 2**62)
gaps = [(b - a) / 1e6 for a, b in zip(pres, pres[1:])]
anim = [g for g in gaps if g <= 60]  # longer gaps are the pauses between key presses
assert anim, "no frames: is the launcher on screen?"
med = statistics.median(anim)
print(f"frames={len(pres)} gap_ms={med:.1f} dropped={100 * sum(g > 1.5 * med for g in anim) / len(anim):.0f}% max_gap_ms={max(anim):.0f}")'
done
