<p align="center"><img src=".github/icon.svg" width="96" height="96" alt=""></p>

<h1 align="center">Lumen Launcher</h1>

<p align="center">
  Your TV apps as tiles, a dock for favourites, and nothing else.<br>
  Tiles on screen in about 0.35 s on a Sony BRAVIA. For Android TV and Fire TV; the interface is in Spanish.
</p>

<p align="center"><b>English</b> · <a href="README.es.md">Español</a></p>

## Features

- **Tiles**: each app's TV banner, or its icon when it has none. Pinned apps sit in a dock.
- **Tile menu** (hold OK, or press Menu): move, pin to / unpin from the dock, hide, and
  uninstall for apps you installed yourself.
  Hidden apps can be brought back from the same menu.
- **Header**: Settings, **Fuentes** (TV inputs such as HDMI) and the network status (cable,
  Wi‑Fi or offline), which opens the network settings.
- **Fast start**: tiles are on screen in about 0.35 s on a Sony BRAVIA (Android 9). The last
  screen is drawn straight from disk before the system is queried,
  and the launcher starts during the boot animation (direct boot). See [BENCHMARKS.md](BENCHMARKS.md).
- **Back goes home**: an optional accessibility service makes Back return to Lumen from apps
  that ignore it, such as live TV or AirScreen.
- **High contrast text**: follows the Android setting with opaque, outlined surfaces.

## Download

Get the APK for your device from the [releases page](https://github.com/jorge-mateu/LumenLauncher/releases) (under **Assets**); the table below
says which one. Then follow [Install](#install).

## Builds

One build per kind of device, so each APK carries only its own code paths:

| Flavor | Device | APK |
|---|---|---|
| `tcl` | TCL TVs | `LumenLauncher-TCL.apk` |
| `sony` | Sony BRAVIA TVs | `LumenLauncher-Sony.apk` |
| `stick` | Other Android TV sticks (no tuner) | `LumenLauncher-Stick.apk` |
| `firetv` | Amazon Fire TV (Fire OS workarounds) | `LumenLauncher-FireTV.apk` |

Requires Android 8.0 (API 26) or later.

## Build

Needs JDK 17 or later and the Android SDK (`sdk.dir` in `local.properties`).

```
./gradlew test                  # unit tests
./gradlew ktlintCheck detekt    # style and static analysis
./gradlew assembleTclRelease    # or assembleSonyRelease, assembleStickRelease, assembleFiretvRelease
```

APKs end up in `app/build/outputs/apk/<flavor>/release/`.

## Install

With ADB debugging on in the TV's developer options:

```
scripts/install.sh <device-ip>:5555 [apk]
```

To install a downloaded APK, pass its path as `[apk]`. Without one the script picks the build for the TV's manufacturer. It also:

- compiles the app to native code, which cuts the time to first tiles by about a third;
- grants `WRITE_SECURE_SETTINGS`, so the Back service can switch itself on again after a force-stop;
- on Fire TV, starts a watcher that brings Lumen up when Home opens Amazon's launcher
  (about 1 s instead of 5). A reboot stops it: run `scripts/fire-tv-home.sh <device>` again.

Then press Home and pick Lumen Launcher if the TV asks for a home app. To use Back-goes-home,
turn on **Lumen: Atrás vuelve al inicio** in the TV's accessibility settings.

## Notes

- Tested on four devices only: a TCL C06 (Android 11), a Sony BRAVIA (Android 9), a Xiaomi Mi TV
  Stick and a Fire TV (Fire OS 7). Other models may need changes.
- Installing the APK alone, without `scripts/install.sh` over adb, leaves out the compilation to
  native code (a slower start until Android has profiled the app) and the `WRITE_SECURE_SETTINGS`
  permission: without it, after a force-stop of Lumen the Back service stays off until you switch
  it on again in the accessibility settings. On Fire TV the Home watcher also needs adb.
- Independent project: not affiliated with or endorsed by Sony, TCL, Xiaomi, Amazon or Google.
  Their names are trademarks of their owners.
- Release builds are signed with your own key when `keystore.properties` exists next to this
  file, and with the debug key otherwise. Create the key once with
  `keytool -genkeypair -keystore lumen-release.jks -storetype PKCS12 -alias lumen -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=Lumen Launcher"`
  and write `keystore.properties` with `storeFile=lumen-release.jks`, `storePassword=`,
  `keyAlias=lumen` and `keyPassword=` (the same password). Keep a copy of both files somewhere
  safe: without them no update installs over a copy signed with that key. A device that has a
  debug-signed copy needs `adb uninstall com.lumen.launcher` once first, which resets the tile order.
- To report a vulnerability, see [SECURITY.md](SECURITY.md).

## License

[GPL-3.0](LICENSE). Copyright © 2026 Jorge Mateu.
