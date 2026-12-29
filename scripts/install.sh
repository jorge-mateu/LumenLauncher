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

# Install the launcher on a connected Android TV and make it start fast.
# Usage: scripts/install.sh <device> [apk]   e.g. scripts/install.sh 192.168.1.X:5555
set -euo pipefail
dev=$1
# Without [apk], the build for this device: tcl, sony, firetv (Amazon), or stick (other Android TV sticks).
brand=$(adb -s "$dev" shell getprop ro.product.manufacturer | tr -d '\r' | tr '[:upper:]' '[:lower:]')
case $brand in tcl|sony) ;; amazon) brand=firetv ;; *) brand=stick ;; esac
apk=${2:-app/build/outputs/apk/$brand/release/app-$brand-release.apk}
pkg=com.lumen.launcher

adb -s "$dev" install -r "$apk"
# A sideloaded app runs interpreted until Android has profiled it. Compiling it to native code
# up front cut the time to first tiles from about 500 ms to about 350 ms on a BRAVIA (Android 9).
# The setting is lost on every reinstall, hence this script.
adb -s "$dev" shell cmd package compile -m speed -f "$pkg"
# Lets the launcher switch its Back service on again after a force-stop (Android switches it off).
adb -s "$dev" shell pm grant "$pkg" android.permission.WRITE_SECURE_SETTINGS
# Fire TV: Home goes to Amazon's launcher first; this watcher brings Lumen back in ~0.1 s (see the script).
if [ "$brand" = firetv ]; then
  "$(dirname "$0")/fire-tv-home.sh" "$dev"
  # Lets the launcher read Fire OS's key log, where Home presses show up (BackToHomeService.watchFireTvHome).
  # Uninstalling the launcher? First: adb shell settings put global com.amazon.tv.oobe.RESTRICT_REMOTE_BUTTONS 0
  adb -s "$dev" shell pm grant "$pkg" android.permission.READ_LOGS
  # The Back service bound before the grants: restart the launcher so it starts reading the log.
  adb -s "$dev" shell "am force-stop $pkg; am start -n $pkg/.MainActivity" >/dev/null
fi
