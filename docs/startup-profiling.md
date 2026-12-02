# Startup profiling on Android TV

Use the same TV, same build, same video/source and starting position. Do not compare
a network first-frame result with an Activity frame duration. Repeat each cold
launch at least five times, record median and range, and keep the original logs.
Do not clear app data or change buffer/decoder settings for this experiment.

## Capture a system trace

The existing `performance` variant is non-debuggable and enables shell profiling
via its variant-specific manifest. Production release configuration is unchanged.
Build it with the existing decoder configuration:

```sh
./gradlew :app:assemblePerformance
```

This variant uses the debug signing key. Do not uninstall a production-signed
installation to install it: use a separate test device or an appropriately signed
test build. The package name is `com.justplus.player.luna`.

On Android 11, with the TV connected to ADB, close the player and force-stop the
app before each cold launch:

```sh
adb shell am force-stop com.justplus.player.luna
adb shell perfetto -o /data/misc/perfetto-traces/luna-startup.perfetto-trace -t 25s -b 32mb -a com.justplus.player.luna sched freq idle am wm gfx view binder_driver dalvik input
```

During the 25-second recording, launch from the launcher or from Just+; capture
those scenarios separately. On firmware with missing trace categories, inspect
`adb shell atrace --list_categories` and omit unsupported categories. After the
recording completes:

```sh
adb pull /data/misc/perfetto-traces/luna-startup.perfetto-trace
adb logcat -d -s LunaStartup LunaSettings LunaPlayback Choreographer OpenGLRenderer
```

Open the trace locally in https://ui.perfetto.dev/. Inspect the main thread,
RenderThread, CPU scheduling and frequency, binder calls and ART work. Search
for `Luna:` sections, including `app.onCreate`, `app.language`,
`model.initializePlayer`, `playlist.buildSources`, and `activity.start`.
If the trace lacks app markers, verify the installed variant and profiler
permissions. A system trace may contain information about other running apps;
review before sharing.

## Compare metrics

- `player firstPreDraw`: Activity creation to first pre-draw callback, not
  confirmed display presentation.
- `player.frameMetrics`: frame duration and breakdown, not complete cold launch.
- `video.firstFrame`: video readiness measured from the player's playlist request.
- `home.rowsReady`: list pre-draw after a request, with `sinceCreateMs` giving a
  consistent Activity-relative clock.
- `LunaSettings firstPageReady` and `pageReady`: initial and category page
  readiness. Test immediate open, cached reopen and rapid navigation.

## Investigate resource lifetime warnings

If Logcat reports `A resource failed to call release/dispose`, that text alone
does not identify the allocating code. Use a separate diagnostic run of the
`performance` APK (see signing note above). Before starting the app:

```sh
adb shell setprop log.tag.LunaResource DEBUG
adb shell am force-stop com.justplus.player.luna
```

Open and close the same video several times; include opening/closing the playlist
and settings if those actions reproduce the warnings. Then collect:

```sh
adb logcat -d -s LunaResource StrictMode System LunaStartup
adb shell dumpsys meminfo com.justplus.player.luna
```

Check for `Resource lifetime diagnostics enabled`. The opt-in StrictMode VM policy
logs allocation stack traces for supported leaked closables, registration and
SQLite objects. It cannot catch every native/vendor resource or prove the absence
of a leak. Memory snapshots should be taken at comparable lifecycle points;
buffer allocations and garbage collection are not by themselves evidence of a leak.
Do not force GC or compare startup speed with diagnostics enabled.

Turn diagnostics off before the next performance measurement:

```sh
adb shell setprop log.tag.LunaResource INFO
adb shell am force-stop com.justplus.player.luna
```

If the firmware refuses the property change or no diagnostic marker appears,
the diagnostic run is not enabled. Review logs for sensitive paths before sharing.

## ART / Baseline Profiles

First inspect the device's dexopt state using `adb shell dumpsys package dexopt`.
An optional diagnostic on a dedicated test device is to compare the same installed
APK before and after full AOT compilation (`adb shell cmd package compile -f -m
speed com.justplus.player.luna`); record success and compilation state. This is
not a Baseline Profile and is not a production fix. Do not reset the compilation
state of the user's normal installation. A production Baseline Profile must be
generated and validated against representative journeys; do not infer one from
Logcat or ship a guessed list of classes.

References:
- https://developer.android.com/guide/topics/manifest/profileable-element
- https://perfetto.dev/docs/learning-more/android
- https://perfetto.dev/docs/reference/perfetto-cli
- https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure
