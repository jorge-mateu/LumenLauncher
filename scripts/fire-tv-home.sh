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

# Fire TV only: makes Home open Lumen in about 1 s instead of 5.
# Fire OS sends Home to Amazon's launcher, then Android holds back other apps' starts for ~5 s.
# The shell user is exempt, but Fire OS 7.6 refuses adb connections from the TV itself, so no app
# can get it (that is what broke Wolf Launcher Manager). This starts a small watcher as the shell
# user from this computer; it keeps running after the computer disconnects.
# A reboot stops it: run this again. Stop it by hand: scripts/fire-tv-home.sh <device> stop
# Usage: scripts/fire-tv-home.sh 192.168.1.X:5555 [stop]
set -euo pipefail
dev=$1
dir=/data/local/tmp

# Kills the previous watcher's process group (the shell loop and its logcat), if it is still ours:
# after a reboot the saved PID may belong to something else.
alive="p=\$(cat $dir/lumen-home.pid 2>/dev/null) && grep -q lumen-home /proc/\$p/cmdline 2>/dev/null"
stop="$alive && kill -TERM -\$p"
if [ "${2:-}" = stop ]; then adb -s "$dev" shell "$stop; rm -f $dir/lumen-home.pid"; exit; fi

adb -s "$dev" shell "cat > $dir/lumen-home.sh" <<'EOF'
#!/system/bin/sh
# Opens Lumen whenever Fire OS starts Amazon's home screen (see scripts/fire-tv-home.sh).
echo $$ > /data/local/tmp/lumen-home.pid
# Any app can log under the ActivityManager tag, so each line's writer is checked: logcat itself
# prints the uid (third field), which an app cannot forge, and only the system's (1000) counts.
logcat -v uid -T 1 -s ActivityManager:I | while read -r day time uid line; do
  [ "$uid" = 1000 ] || continue
  case "$line" in
    # Only the system's start (uid 1000, the Home key): Amazon's settings app opens the same
    # screen from its own uid to show the settings menu, and that must stay.
    *"cat=[android.intent.category.HOME]"*"cmp=com.amazon.tv.launcher/.ui.HomeActivity"*"from uid 1000")
      am start -n com.lumen.launcher/.MainActivity >/dev/null 2>&1 ;;
  esac
done
EOF
# setsid makes the watcher a process-group leader, so stop can end the whole pipeline.
adb -s "$dev" shell "chmod 755 $dir/lumen-home.sh; $stop; setsid nohup $dir/lumen-home.sh >/dev/null 2>&1 </dev/null & sleep 1; $alive && echo 'watcher running'"
