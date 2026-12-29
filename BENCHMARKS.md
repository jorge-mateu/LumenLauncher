# Cold-start benchmark

Device: Sony BRAVIA 4K GB (Android TV 9), 21 tiles, 2 Watch Next cards, 20 channels.
Each row is the median of 5 cold starts. Run-to-run noise is about ±100 ms.

```
scripts/bench.sh 192.168.1.X:5555 app/build/outputs/apk/release/app-release.apk 5
```

| Variant | Hypothesis | window | tiles | list | art | draw (main thread) | shelf | Correct? | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| baseline (debug) | current path | 1084 | 1296 | 669 | 176 | 481 | 1105 | yes | — |
| v1 release + R8 | debug builds are slow | 681 | 684 | 485 | 160 | 47 | 500 | yes | accepted |
| v2 inputs concurrent | TV inputs queried after apps | 588 | 590 | 405 | 164 | 58 | 532 | yes | kept, gain within noise |
| v3 both app queries concurrent | queries run back to back | 631 | 623 | 413 | 166 | 59 | 557 | yes | rejected, no gain |
| v2 rerun (shipped) | confirm | 636 | 659 | 411 | 169 | 55 | 578 | yes | — |

All times in ms, measured from `onResume`, except `window` (`am start -W` TotalTime).
Correctness gate: unit tests pass, no crash in logcat, same tile/card counts as baseline.

Remaining cost is `list` (~410 ms): PackageManager queries plus label loading in a cold process.

## Second pass: draw first, revalidate after

Protocol change: Settings is brought to the front before the launcher is killed. Killing it
while it is on screen makes the system reopen a home app, so the next start was not cold.
New metrics: `first` is when tiles are first on screen; `posters` is from a shelf being drawn
to its last poster being shown.

| Variant | first (tiles on screen) | full load done | art | redraw after revalidate | shelf | posters |
|---|---|---|---|---|---|---|
| baseline, TV idle | 668 | 668 | 151 | — | 563 | 767 (downloaded) |
| snapshot + tile/poster disk caches | 518 | 792 | 85 | 1 | 603 | 379 (from disk) |
| + compiled to native (`scripts/install.sh`) | 351 | 635 | 46 | 0 | 439 | 385 (from disk) |

What changed:

- The tile list and each finished tile bitmap are saved; a cold start draws them straight
  from disk, then runs the full load and redraws only if something differs (it did not: 0-1 ms).
- Posters are downloaded once and kept in `cacheDir/posters`.
- Glyph bitmaps are prepared off the main thread.
- `scripts/install.sh` compiles the app to native code after installing. A sideloaded app
  otherwise runs interpreted; this alone took `first` from about 500 ms to about 350 ms.

Tried and dropped: caching tiles as raw pixels instead of PNG was meant to cut the snapshot
read time, but the read stayed at about 200 ms either way. Raw was kept only because it is
simpler to read back; it is not a measured win.

A run taken while another app was playing video showed tiles at 1149 ms. That was the TV
being busy, not a regression: the idle baseline above matches the first pass.

## After a TV restart

`scripts/boot-bench.sh <device> [runs]` reboots the TV and prints milestones in ms since power-on.

Before, Android would not start this launcher until the user was unlocked, which happens just
after Sony's boot animation. Until then it showed its own blank fallback screen (`FallbackHome`).
The launcher is now marked `directBootAware`: it starts during the boot animation, draws its
saved snapshot (tiles and shelf) and waits for the unlock before checking the live app list.
Saved state moved to device-protected storage, the only storage readable before unlock.

| Milestone (seconds since power-on) | Before | After |
|---|---|---|
| Launcher process started | 44.1 | 24.1 / 26.2 |
| Tiles on screen | 45.8 | 25.3 / 26.9 |
| Boot animation ends | 41.8 | 32.7 |
| Visible wait after the animation | about 4 s (blank, then loading) | none: already drawn |

One "before" run and two "after" runs. The boot animation also ended about 9 s earlier in the
one run where both were logged; with a single sample that is not a measured claim.
After unlock the live check took about 3 s (the system is busy), hidden behind the snapshot.

## Coming back to the home screen, and compared with at4k

`scripts/home-bench.sh <device> <package/.Activity>` measures, without stopping the app (a
force-stop also switches off its accessibility service):
- **home_cpu_ms:** CPU the launcher burns each time you return to it from another app (median of 5).
- **Janky / p50 / p90 / p99:** frames while moving 10 down and 10 up with the remote.
- **Memory.**

`am start -W` TotalTime is not used: on Android 10+ it repeats a stale value for a task that is
only brought to the front.

### Lumen on the BRAVIA (TV1: MT5891, 2 GB, 1080p, 60 Hz)

| | Before | After |
|---|---|---|
| CPU per Home press | 570 ms | **20–30 ms** |
| Janky frames (remote scrolling) | 53 % | 7–25 % (1.6 % at steady state) |
| p50 / p90 frame time | 17 / 21 ms | 10–12 / 15–18 ms |
| Memory | 84 MB | 54–69 MB |
| Cold start to first tiles (`bench.sh`) | 392 ms | 404 ms (within noise) |

What changed:
1. Home no longer reloads the apps unless `PackageManager.getChangedPackages` reports a
   change, or 10 min have passed (for TV input names). It no longer reloads the shelves unless
   the TV provider notified a change (a `ContentObserver` on Watch Next, previews and channels).
2. The Back service subscribes to window-state events only. On Android 9+, every app (Lumen
   included) builds content-changed events on each layout once any service asks for them.
   Measured with the service on vs off: +70 ms CPU per Home and 81 ms p99 spikes.
3. Tiles have no resting shadow; only the focused one gets `translationZ`. A/B/A/B on TV1,
   60 key presses each run: janky frames 42 % → 16–21 %, p50 15 → 11 ms.
4. Small fixes:
   - the contrast is reapplied only when the setting changed;
   - the network icon is redrawn only when it changes;
   - a missing cached tile shows the app icon instead of discarding the whole snapshot;
   - the TV inputs query no longer waits behind the shelf queries on the `io` pool.

### Lumen vs at4k 1.3 on the same TV (TV2: TCL, MT5867, 1 GB, 720p)

Lumen was installed only for the test, without being made the default, and then uninstalled.

| | at4k 1.3 | Lumen |
|---|---|---|
| CPU per Home press | 1070–1080 ms | **20 ms** |
| Janky frames | 36–48 % | **1.4–11 %** |
| p50 / p90 frame time | 15–16 / 36–44 ms | **7–8 / 11–20 ms** |
| Memory | 53–56 MB | 50–54 MB |
| APK size | 7.7 MB | 88 KB |

Two runs each, alternated. Cold start was not compared: at4k's accessibility service keeps its
process alive, and a force-stop would have switched that service off.

## Build of 26-nov vs build of 27-nov (2026-11-28)

Run on the BRAVIA (TV1), alternated A/B/A/B. Each cell shows two rounds, and each
round is the median of 5. `bench.sh` gives the cold start and `home-bench.sh` gives the rest. Live TV
had been playing just before, so absolute times are higher than in the sections above; only
the comparison counts. Tile, Watch Next and channel counts matched (20/2/20). No crash.

| | 26-nov (14:20) | 27-nov (20:04) |
|---|---|---|
| first (tiles on screen) | 937 / 929 | **882 / 785** |
| window (`am start -W`) | 1840 / 1660 | 1698 / 1495 |
| CPU per Home press | 30 / 30 | 30 / 30 |
| Janky frames | 33 % / 28 % | 29 % / 35 % |
| Memory (PSS) | 60 / 61 MB | **47 / 44 MB** |

Verdict: 27-nov is shipped on both TVs. Memory is lower by about 15 MB (JPEG posters decoded as
RGB_565). First tiles is about 100 ms faster, which is at the edge of the noise. Smoothness is
unchanged.

## Optimization loop: cold start after the launcher was killed (2026-11-28)

On a 1 GB TV the system kills the launcher while another app runs, so a Home press becomes a cold
start. Metric: `tiles_drawn_ms`, from the process start to the end of the first frame that holds
the tiles (new `BOOT tiles_drawn` mark). TCL C06 (Android 11, 1 GB, 720p, 14 tiles),
A/B/A/B, each cell the median of 5. Correctness gate: unit tests pass, no crash, same tile count.

```
scripts/bench.sh 192.168.1.X:5555 <apk> 5
FRONT=org.videolan.vlc/.StartActivity scripts/bench.sh 192.168.1.X:5555 <apk> 5   # BRAVIA
```

| Variant | Hypothesis | tiles shown | **tiles drawn** | Verdict |
|---|---|---|---|---|
| v0 (shipped + timing logs) | — | 424 / 606 / 439 | 470 / 687 / 466 | baseline |
| v1 snapshot read from `onCreate` | the disk read waits for `onResume` | 422 / 361 / 411 / 405 | 494 / 423 / 475 / 446 | rejected: drawn gain within noise |
| v2 v1 + tiles built inside `onResume` | tiles miss the first frame | 279 / 298 | 468 / 484 | rejected: tiles exist 120 ms sooner but reach the screen no sooner |

A systrace of one cold start (ms since system_server asked for the process) shows why:

| Step | Start | Takes |
|---|---|---|
| zygote fork | 0 | 129 |
| `bindApplication` (47 ms opening the dex) | 151 | 102 |
| `activityStart` (`onCreate`) | 258 | 129 |
| `activityResume` | 395 | 108 |
| first frame, of which RenderThread EGL and surface setup is 64 ms | 504 | 167 |

The main thread waits for a CPU only 11 ms in that time; it sleeps 231 ms on binder calls (37 calls,
54 ms, none over 8 ms) and on the RenderThread. About three quarters of the cold start is Android's
own process, window and GPU setup, which no change in the app can remove. The full load's
`parallelStream` threads fight over the `ResourcesManager` lock for up to 390 ms, but the main
thread waits on it only 2 ms, so the first frame is not affected.

Measurement fixes kept: `FRONT=` (Sony's Settings is a translucent panel, so the system restarts the
launcher behind it and the start was not cold), a retried `logcat -c` (it fails at times on the
BRAVIA), a missing-log check, and every `BENCH`/`BOOT` value in the output. Injected keys
(`input keyevent`) skip accessibility key filters, so key mappings are tested with the remote.

## No top shelf (2026-11-28)

The user removed what the top shelf showed: first app recommendations (preview programs), then
Watch Next, then the live-channel cards. With nothing left the shelf itself went: no channel,
Watch Next or preview queries, no poster pool, no `shelves.tsv`, no TV-listings permission, no
watch-time receiver.

TCL C06 (Android 11, 1 GB, 720p, 15 tiles), alternated v1/v0/v1, each cell the median of 5.
Correctness gate: unit tests pass, no crash, same tile count. `v0` needs
`pm grant com.lumen.launcher android.permission.READ_TV_LISTINGS` after installing it, or its
shelf is empty and it looks faster than it is.

```
scripts/bench.sh 192.168.1.X:5555 <apk> 5
scripts/home-bench.sh 192.168.1.X:5555 com.lumen.launcher/.MainActivity
```

| Variant | tiles drawn | apps_ms | shelf work per load | PSS | CPU per Home | janky | Verdict |
|---|---|---|---|---|---|---|---|
| v0 (channel shelf only) | 567 / 574 | 871 / 572 | 697 / 613 ms | 44 / 44 MB | 20 ms | 2.9 % / 0 % | — |
| **v1 no shelf** | **486 / 553** | 523 / 626 | **none** | **38 / 36 MB** | 20 ms | 3.1 % / 0 % | shipped on both TVs |

Memory is 6–8 MB lower in both rounds, and the 0.6–0.7 s of background shelf work per load is gone.
Tiles drawn is about 50 ms sooner, within the ±100 ms noise: not claimed. No further cold-start
variant was tried: the systrace above puts three quarters of it in Android's own setup.

`bench.sh` now prints rows without a `channels=` log line (it used to exit silently under
`set -o pipefail`).

## App switching: L1 no transition animations (2026-11-28)

Apps open with `ActivityOptions.makeCustomAnimation(this, 0, 0)` and `Theme.Lumen` has
`windowAnimationStyle @null`, so neither opening an app nor coming back Home animates (both TVs run
the system animations at 0.5× scale). ENTER on a dock tile → the app resumed (`onResumeTopActivity`),
TCL C06, 3 runs: L0 71 / 28 / 29 ms, L1 37 / 34 / 25 ms: Lumen hands over in ~30 ms either way; the
visible switch then waited for the system animation, which L1 removes. The animation itself is not in
any log reachable over adb (no `Displayed` for an app brought back to front, no screen capture over
TCL's video plane), so its duration is not measured here. Home, Back and the Back service still work.

## Optimization loop: first boot after a TV restart (2026-12-20)

Operation: TV restart → home screen visible. Metric: `anim_end` (`sf_stop_bootanim`, ms since
power-on; new in `boot-bench.sh`). BRAVIA only; the TCL was not rebooted (its network adb is not
known to come back). Baseline, 3 restarts of the build of 2026-12-19:

| Restart | AMS ready | Lumen process | Lumen tiles drawn | `enable_screen` | Animation ends | Wait after tiles |
|---|---:|---:|---:|---:|---:|---:|
| 1 | — | 24,482 | 25,623 | 25,764 | — | — |
| 2 | 26,388 | ~28,290 | — (marks missing from the log) | 29,363 | 37,752 | ~8.4 s |
| 3 | 22,124 | 23,888 | 24,939 | 24,962 | 30,919 | 6.0 s |

Where the time goes:

- 22–26 s: Android boots up to the point where it starts any home screen. Not the launcher's.
- ~1.1 s: Lumen, process start → tiles drawn (twice a normal cold start: the system is busy).
  `enable_screen` follows within 25–140 ms, so this second is on the boot path.
- 6–8.4 s: Sony's boot animation finishing. `/system/media/bootanimation.zip` (`desc.txt`, 60 fps)
  has only play-to-completion parts: after the stop request it ends the current loop of `part2`
  (181 frames, up to 3.0 s) and then plays `part3` and `part4` (4.1 s with their pauses). Nothing
  else is logged in that time; the launcher has been drawn since before it started. Read-only
  system file: no change without root.

First pass, nothing built: the only launcher-side lever is that ~1.1 s, already ~3/4 platform cost (see
the cold-start loop above); a gain of 0.1–0.2 s would be hidden by the 3 s loop and by the ±3 s
between restarts (AMS ready 22.1 vs 26.4 s). Not confirmed live: adb over the network only comes
up when the boot is over, so the stop request's time is inferred from the animation's structure.

Second pass. A new `BOOT idle` mark (the main thread's first idle after `onResume`) showed what the
system waits for: `enable_screen` follows the idle by 5–20 ms, and the idle only came once the saved
tiles were drawn. `boot-bench.sh` now reads the marks right after the boot (25 s later the log had
dropped them in 3 of 8 runs).

| Variant | Hypothesis | Process start → idle (ms) | Animation ends (ms) | Correct? | Verdict |
|---|---|---|---|---|---|
| baseline (idle mark only) | — | 946, 1,244 (+ 1,074 and 1,282 to `enable_screen`, first pass) | 30,885 / 32,665 / 30,644 / 30,629 | yes | — |
| **B1: before unlock, the saved tiles are built after the first idle** | the idle waits for the tiles; the animation covers the screen 4 s more anyway | **748, 698, 762** | 34,299 / 30,633 / 30,572 | yes: 15 tiles, drawn ~170 ms after the idle | **promoted (v0.2.1)** |

The stop request goes out ~0.3 s sooner in every run. The animation's end moved in none of these
runs: it ends on `part2`'s 3 s loop, so 0.3 s only shows when it crosses a loop boundary (about one
restart in ten, then 3 s sooner); not observed yet. v0.2.1 also posts the tiles instead of building
them inside the idle handler, so the system hears of the idle first (`enable_screen` came ~95 ms
after the idle in B1's runs). Starts other than a locked boot are unchanged (`unlocked` is true).
Rollback: `runOnUiThread { render.run() }` in `refreshApps`.

```bash
scripts/boot-bench.sh 192.168.1.X:5555 3   # idle - proc_start; anim_end
```

## v0.2.1 full baseline, smoothness at 50 Hz, and Rust (2026-12-20, nothing promoted)

BRAVIA, `FRONT=org.videolan.vlc/.StartActivity`, `bench.sh … 5` and `home-bench.sh` (3 runs):

| Metric | v0.2.1 | Earlier best (this TV) |
|---|---:|---:|
| Cold start, tiles drawn (median of 5) | 418 ms | 404 ms to first tiles |
| CPU per Home press | 30–40 ms | 20–30 ms |
| Memory (PSS) | 19–22 MB | 44–47 MB (with the shelf) |
| `gfxinfo` janky / p50 / p90 | 70–73 % / 18 / 21–27 ms | 7–25 % / 10–12 / 15–18 ms |

The janky figure is not a regression. `framestats` puts the UI thread under 2 ms a frame and the
draw commands at 3.9 ms; the rest is `SwapBuffers` waiting for the display. SurfaceFlinger's own
presentation times (new `scripts/fluid-bench.sh`) show a frame every 20.0 ms: this panel is running
at 50 Hz (SurfaceFlinger still reports a 60 Hz mode), so every frame passes gfxinfo's 16.7 ms
deadline while none is late on screen:

```
scripts/fluid-bench.sh 192.168.1.X:5555 3
frames=65 gap_ms=20.0 dropped=2% max_gap_ms=40
frames=63 gap_ms=20.0 dropped=0% max_gap_ms=20
frames=65 gap_ms=20.0 dropped=2% max_gap_ms=40
```

One layer on screen (Lumen's, hardware-composed). No variant was built: the focus animation
already gets a frame into every refresh. Read `home-bench.sh`'s janky column on this TV only
together with `fluid-bench.sh`.

Rust (`rust-anything analyze .`, v6.1.0): "No unit is a safe first port yet". The main unit is
blocked (Android framework classes) and the four "ready" units are the 4-line `Brand.kt` constants.
The launcher's own CPU is 30–40 ms per Home press and under 2 ms a frame; artwork decoding is
already native (`BitmapFactory`). Not ported.

TCL C06, same day, v0.2.1 (`bench.sh … 5`, `home-bench.sh` twice, `fluid-bench.sh … 3`):

| Metric | v0.2.1 | Earlier (v1 no shelf) |
|---|---:|---:|
| Cold start, tiles drawn | 411 / 437 ms | 486 / 553 ms |
| CPU per Home press | 20 ms | 20 ms |
| `gfxinfo` janky / p50 / p90 | 0 % / 7 / 9–10 ms | 3.1 % / 0 % |
| Presented frames (`fluid-bench.sh`) | every 20.0–20.1 ms, 0 % dropped | — |
| Memory (PSS) | 28–37 MB | 36–38 MB |

Nothing to optimize here either; this panel also runs at 50 Hz. One measurement fault was found
and fixed: `bench.sh` and `home-bench.sh` started the launcher with a bare `am start -n`. After
`bench.sh`'s force-stop that creates a standard-type `MainActivity`, and the next Home press adds
the real home one: `dumpsys meminfo` showed `Activities: 2`, and the copy stayed on the TV. Both
scripts now start it as Home does (`-a android.intent.action.MAIN -c android.intent.category.HOME`):
`Activities: 1` after a full run. The memory cost of the copy was not isolated (PSS moves 28–37 MB
with one instance, depending on what was scrolled). A viewer can only get the copy by opening
"Lumen" from the TV's app drawer while its process is dead; not changed in the app.

## Measurement rules (2026-12-26)

- A difference counts only when both builds are measured the same day on the same TV, alternated
  (A/B/A/B), and their `[min..max]` ranges do not overlap. Figures from different days are
  reference only: the panel's refresh (60 Hz on the BRAVIA today, 50 Hz on 2026-12-20), the
  number of tiles and what the TV was doing before all move them.
- `bench.sh` runs one uncounted warm-up pass (the first start after an install took 607 ms against
  394-430 on the BRAVIA, 1205 against 243-396 on the TCL) and prints `median[min..max]`.
- `home-bench.sh` presses right and left: the dock does not move on up and down, so the old
  20 presses drew only 16-42 frames. Its frame figures from before this date used up/down.
- `home_cpu_ms` counts 10 ms ticks: 20 and 30 ms are the same result.

## Optimization loop: the dock bar over an app (2026-12-26)

Operation: Home pressed over another app → the bar's first frame on screen. Metric: `first_ms`
(Home released → first frame presented, from SurfaceFlinger), new `scripts/bar-bench.sh`. adb's
`input keyevent` never reaches the Back service, so the script presses Home and Back through a
virtual HID remote (`hid`). TCL C06 (Android 11, 50 Hz, 5 dock tiles), Settings underneath.
Correctness gate: unit tests, ktlint, detekt and kover pass; no crash; 5 tiles; the bar looks
the same in a screenshot. Budget: 3 variants, TCL only; one was enough.

```bash
scripts/bar-bench.sh 192.168.1.X:5555 5      # pass 0 is the first show, then 5 warm ones
```

Baseline (v0 = shipped + the `wait_ms`/`key_at` log): warm `first_ms=66[62..72]`, of which
`show()` is 13 ms and the key's way to the service 2 ms; the rest is the new window's first frame.
The slide then takes 5 frames (about 100 ms: both TVs run animations at 0.5×). The first show
after the process starts was slower: `show()` 29–41 ms, `first_ms` 55–103.

First show, 4 process restarts a round (`am force-stop`, Home, 10 s, `bar-bench.sh <dev> 0`),
alternated:

| Variant | Hypothesis | `bar_ms` | `first_ms` | Correct? | Verdict |
|---|---|---|---|---|---|
| v0 | — | 29–41 | 65 61 96 103 / 56 65 93 92 / 64 80 55 77 | yes | baseline |
| **v1: frosted background built when the service connects** | the first show builds it inside the key callback | 11–18 | 81 51 68 65 / 33 37 38 67 / 41 39 37 47 | yes | **promoted** |

v1 takes about 20 ms out of the first `show()`. On screen the first show came about 30 ms
sooner in the last two alternated pairs (ranges do not overlap); in the first v1 round it did
not (51–81), so call it one frame or two, not a fixed figure. Warm shows are unchanged:
`first_ms=57[38..71]`, `bar_ms=10[10..11]` (not alternated against v0). Cost: the 0.3 MB bitmap is
allocated at connect instead of at the first Home press. Rollback: delete `bar.warmUp()` in
`BackToHomeService.onServiceConnected`.

v0.2.3 also opens the bar on Home's press instead of its release, which takes the time the button
is held out of the wait (not measured: it is the viewer's finger, and `first_ms` now counts from the
press). Holding Home past the system's long-press time (400 ms on both TVs) goes on to the full home
screen. Checked with the virtual remote on both TVs: short press opens, Back closes, a second Home
or a 1.5 s hold goes home. Not tried: keeping the window always attached would save its creation
but leaves an overlay above the video for good.

Measurement notes: a network adb session hung for good once (the script's calls now time out
after 30 s); after reconnecting, the first two restarts gave `NO BAR` (the Back service was not
bound yet after 10 s). Not run on the BRAVIA.
