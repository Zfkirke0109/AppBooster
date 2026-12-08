# S26 Ultra validation

The connected handset on October 26, 2026 is SM-S948U (`m3q`), Android 17/API 37,
One UI 9 (`90000`), build S948USQS4BZIG, patch 2026-10-05. DroidBridge 0.5.8
provides Shizuku shell UID 2000; root is unavailable. The initial installed version
was 1.7.4/10704. The update uses the existing 1.7.4 Android 17 code line, not the
older default branch.

## Observed hardware and ART

- QTI SM8850, platform `canoe`, arm64-v8a only, ART `oryon` / features `default`.
- 4096-byte pages; 11,350,976 KiB reported physical memory.
- CPU policy 0: CPUs 0-5, maximum 3,628,800 kHz. Policy 6: CPUs 6-7,
  maximum 4,742,400 kHz. No assumed S23 core mask is appropriate here.
- Google ART module 374200160. `speed`, `speed-profile`, `verify`, `--full`,
  verbose output and `-p PRIORITY_BACKGROUND` are advertised by the live help.
- Background dex2oat thread/CPU-set properties are empty. ART selects its defaults;
  empty properties do not mean that compilation is unavailable.
- Initial thermal status 0; battery 17%, charging, 30.7 C. A subsequent sample
  was 25%, charging, 31.7 C. Existing 35% battery and severe-thermal guards stay.
- The app's own primary dex initially reports `verify` / reason `install`.
  Bounded UID logcat reads succeeded but contained no app records. Exit history
  showed Samsung prelaunch and empty-process cleanup, not a recorded crash.

At 21:49 PDT, with battery 43% and thermal status 0, a single-package smoke test
against the installed OptiDroid 1.7.4 ran the new command shape:

```sh
cmd package compile -m speed-profile -f --full -v -p PRIORITY_BACKGROUND com.zfkirke0109.galaxyoptidroid
```

Shell exit was 0. ART reported `actualCompilerFilter=speed-profile`,
`status=PERFORMED`, wall time 364 ms, CPU time 1190 ms, size 9,070,712 bytes
(previous 3,853,952 bytes), and `Final Status: PERFORMED`. A fresh package dump
confirmed `arm64: [status=speed-profile] [reason=cmdline]`. This verifies the
command on the actual S26 and improves that package's observed compilation state;
it does not verify a new APK installation or demonstrate faster startup.
The original 1.7.4 APK was backed up on the phone and its SHA-256 matched the
installed APK. No app data, profiles, security protections or system properties
were reset.

## Update behavior

Version 1.8.0 detects compiler capabilities for every optimization mode and
requests background resource priority only when advertised. Android still selects
the ISA, affinity and dex2oat threads. Packages remain serialized. The exact
priority flag is retained in each step's existing command telemetry.

Unknown/legacy help retains the basic command. Full-scope mode continues to
require explicit capability evidence. Help parsing stops before the next command
so unrelated install options cannot enable compile flags. This is a resource
policy improvement; launch-time or battery improvements require measurements.

## Desktop validation helper

The existing helper keeps its S23 default and accepts an explicit expected model:

```powershell
.\tools\Invoke-S23Validation.ps1 -Action NewSession -ExpectedModel SM-S948U -Serial <ADB_SERIAL> -ApkPath <SIGNED_APK>
.\tools\Invoke-S23Validation.ps1 -Action StartCapture
.\tools\Invoke-S23Validation.ps1 -Action Install
.\tools\Invoke-S23Validation.ps1 -Action Launch
.\tools\Invoke-S23Validation.ps1 -Action Snapshot
.\tools\Invoke-S23Validation.ps1 -Action StopCapture
```

The historical `s23_` directory prefix remains compatible with existing sessions;
`session.json` records the actual and expected models. Snapshots include allowlisted
SoC/ABI/page-size/CPU-policy/ART facts. Capture no longer clears logcat buffers and
is restricted to OptiDroid execution tags. Supplement it with a bounded app UID
crash-log read when investigating an app failure.

## Runtime acceptance gates

1. Check package, version and signer; install as an update without clearing data.
2. With battery at least 35%, analyze and optimize a selected ordinary app using
   Shizuku, then check the actual per-container compiler filter and exported totals.
3. Confirm cancellation, low-battery and thermal guards, screen-off behavior, and
   legacy S23 command fallback. A full-device forced compile is unnecessary.
4. Use the existing measured-startup workflow for comparable before/after results.
   Do not infer a speedup from successful compilation or a shorter repeat run.

See [primary-source research](s26-ultra-art-research.md).

## Installed 1.8.0 and follow-up diagnostics

Version 1.8.0/10800 installed in place on October 26 at 23:17 PDT. Package Manager
accepted the update, retained the original first-install time and app-data inode,
and the installed APK SHA-256 matched the verified signed build. The observed main
activity launched successfully. A background-priority speed-profile smoke test
returned PERFORMED and a separate dexopt query confirmed the arm64 filter.

On October 27 the unlocked phone rendered the Settings and Dashboard screens.
An existing full-scope speed run exposed the actual app-generated command with
`-p PRIORITY_BACKGROUND`; its parent process was OptiDroid's Shizuku shell service.
The automatically exported canceled-run telemetry recorded 105 attempted commands,
all with background priority, 103 newly verified requested-filter results, 59
already-matching packages, one Android-adjusted filter, two not-applicable packages,
zero failed/refused commands and 435 unprocessed packages. Totals reconciled to 600.
The 162 matching results shown in the UI include the 59 already-matching packages.
No new app crash or ANR exit record was observed in bounded diagnostics.

The run continued after battery fell below the configured 35% guard. Source
inspection confirmed that battery and thermal state were checked only at batch
start; storage alone was checked before each compile. The run was stopped using
the app's normal Stop control. Version 1.8.1 rechecks the existing device guard
immediately before each compile, before marking that step running. Low battery
or severe thermal state then uses the existing paused-run path, preserving
completed counts and pending steps. An in-flight compile can finish before the
next boundary check. Regression cases reproduce battery and thermal changes after
the first successful compile. No battery or thermal readings were falsified on
the physical handset.

Landscape observation at the phone's 1.08 font scale also showed cramped wrapping
in the result card. This is a separate UI finding; it does not establish a compile
failure or a startup/battery improvement.

The unchanged app code passed all 342 JVM tests and all 27 Android 17 tests on the
PR run. The push run repeatedly hit the full Google APIs emulator's pre-test
`mapper.ranchu` DMA assertion. Runtime CI now uses the SDK's API 37 `google_atd`
image, retaining every instrumentation assertion and the SDK/shell identity
checks. This suite does not assert hardware-rendered screenshots. The full-image
navigation and thumbnail workarounds are no longer needed for the ATD job.
Physical Samsung observations remain separate from emulator runtime evidence.

## Completed 1.8.1 run and 1.8.2 corrections

The October 27 full-scope speed run completed in 30 minutes 46 seconds. Its export
reconciled 600 targets: 412 newly verified, 162 reported already matching, eight
Android-adjusted results, 18 not applicable, and no failed or unprocessed packages.
All 421 attempted commands used background priority. No failed/canceled ART status
was found in those exported attempts. Retained post-run Logcat and exit history
showed no new app crash or ANR; the bounded Logcat capture is not a complete record
of every event throughout the run.

Source-level regressions exposed failure-status classification independent of that
successful device run. Version 1.8.2 rejects explicit ART failures/cancellations
despite exit zero, prevents those measurement results from authorizing after
captures, remembers an unsupported legacy check, and prevents executable APKs
from being excluded by overlay-name substrings. The landscape pane scrolls and
its result actions adapt to narrow widths. See the
[post-run fix plan](plans/2026-10-27-post-run-fixes.md) for the acceptance tests.

## One UI 9.5 update check

On December 7, 2026 the handset reports One UI 9.5, Android 17, build
`CP4A.261205.008.S948USQU6ZZKU`, baseband `S948USQU6CZKU`, kernel
`6.12.69-android16-6`, security patch 2026-12-05, Knox 3.15 (API level 42) and
SELinux enforcing. The bootloader stays locked and root is unavailable; Shizuku
shell access remains the only privileged path. The earlier October observations
above were made on build S948USQS4BZIG and must be re-checked on this build.

Version 1.9.0 needs no build-specific command change: compile options are read
from the live help output on every run. Because the Android build fingerprint
changed, plans paused or interrupted before the update are not resumed; the next
run builds a fresh plan.

### Read-only phone check

Paste this block into a Shizuku shell (`rish`) or an `adb shell` session. It only
reads properties, help text and dumps; it changes no setting, app data or file.

```sh
pkg=com.zfkirke0109.galaxyoptidroid
echo "== device"; getprop ro.product.model; getprop ro.build.display.id; getprop ro.build.version.security_patch
getprop | grep -E 'ro\.build\.version\.(sdk|release)'
echo "== ART"; getprop dalvik.vm.isa.arm64.variant; getprop dalvik.vm.isa.arm64.features
cmd package help | grep -iE 'compile|PRIORITY|--full|speed|verify' | head -40
echo "== dexopt format"; dumpsys package dexopt | head -40
echo "== thermal"; dumpsys thermalservice | head -15
echo "== OptiDroid"; dumpsys package "$pkg" | grep -E 'versionName|versionCode|targetSdk' | head
echo "== exits"; dumpsys activity exit-info "$pkg" | head -40
echo "== memory limiter"; am memory-limiter status 2>&1 | head -20
```

Expected on this build:

1. Model `SM-S948U` and display ID `CP4A.261205.008.S948USQU6ZZKU`.
2. ART variant `oryon`. The help lists `speed`, `speed-profile`, `verify`, `--full`
   and `-p PRIORITY_BACKGROUND`. If an option disappears, OptiDroid falls back to
   the basic command automatically; Full Compile mode still requires `--full`.
3. The dexopt dump keeps per-package `[package]` blocks with lines such as
   `arm64: [status=speed-profile] [reason=cmdline]`, which the parser reads.
4. After installing 1.9.0, OptiDroid reports `targetSdk=37`.
5. Exit history and memory-limiter status are informational. A recent OptiDroid
   exit described as `MemoryLimiter` (or reason 17 on API 37.2) means Android's
   per-app memory limit ended it; a resumed run now says so in the activity feed.

### Observed on December 7, 2026

The read-only check ran in a Shizuku shell (`rish`) after OptiDroid 1.9.0 was
installed.

- `SM-S948U`, display ID `CP4A.261205.008.S948USQU6ZZKU`, security patch
  2026-12-05. `ro.build.version.sdk` is 37 and `ro.build.version.sdk_full` is
  37.2 (Android 17 QPR2), so memory-limiter kills should report reason 17.
- ART variant `oryon`, features `default`.
- The `compile` help still offers everything OptiDroid sends: `-m` with
  `speed`, `speed-profile` and `verify`; `-p` with `PRIORITY_BOOT`,
  `PRIORITY_INTERACTIVE_FAST`, `PRIORITY_INTERACTIVE` and `PRIORITY_BACKGROUND`;
  `-f`; and `--full` ("Dexopt all above. (Recommended)"). The filtered help
  hides the `-v` line, but the run below verified every package from the
  compile command's verbose output, so `-v` is still supported.
- The dexopt dump keeps per-package blocks such as
  `arm64: [status=speed-profile] [reason=bg-dexopt] [primary-abi]`.
- OptiDroid reports `versionName=1.9.0`, `versionCode=10900`, `targetSdk=37`.
- Thermal status 0 (AP 38.5 C, battery 24.8 C).
- The memory limiter is on (`limits=true killing=true`), with
  `visible: mem=8192MB swap=4096MB anonSwap=12288MB` and
  `not-visible: mem=4096MB swap=4096MB anonSwap=8192MB`. OptiDroid's recent
  exits used 71 to 90 MB RSS.
- OptiDroid's six recorded exits (December 4 to 7, before 1.9.0) all happened
  while it was cached in the background (importance 400): four `LOW_MEMORY`
  (reason 3) and two reason 13 with Samsung descriptions `Chimera #0` and
  `AL_Kill : over 1 slots`. None came from the memory limiter. Two low-memory
  exits also carry a non-user-perceptible ANR record with a 10-second timeout.

A full `speed` run with 1.9.0 then completed on the phone (run
`1796682415451`, 14:27 to 15:15 PST):

- 655 packages targeted and 570 compiled. 553 were verified at `speed` and
  none failed. 65 were already at `speed` and 20 have no code to compile.
- ART kept 17 packages at another filter, for example
  `com.google.android.youtube` at `verify`. OptiDroid reports these as
  OS-adjusted, so the run ended `COMPLETED_WITH_ISSUES`.
- Every compiled package was verified with `source=compile-verbose-output` and
  shell exit code 0. The slowest was `com.facebook.katana` at 55 seconds.
- The worker logged no Android stop during the 48-minute run.

### Acceptance checks for 1.9.0

These combine the phone checks still open on PRs 8 and 9 with the 1.9.0 changes.

1. Verify package, version 1.9.0 (10900) and signer, then install as an update.
   Never uninstall or clear data to work around a signing mismatch.
2. With battery at least 35%, analyze and optimize one ordinary app, then check
   its per-container compiler filter and the exported totals.
3. Stop Shizuku during a run: the run pauses. Restart Shizuku and press Start with
   the same mode: it resumes from the pending package.
4. Leave a run going with the screen off. If Android stops it, the dashboard shows
   Paused with Android's reason instead of Canceled, and Start resumes it.
5. Run one Performance-tab before/after comparison for a selected app.
6. Check the dashboard and result panes in landscape at the phone's font scale.

Android documents its own test switches for the dataSync time limit and the memory
limiter. They change device settings, so they are not part of this read-only check.
