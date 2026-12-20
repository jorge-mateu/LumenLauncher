#!/usr/bin/env bash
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
if [ "$brand" = firetv ]; then "$(dirname "$0")/fire-tv-home.sh" "$dev"; fi
