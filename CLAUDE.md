# CLAUDE.md

Project rules for coding assistants (Claude Code reads this file) and for human
contributors.

## What this is

A minimal Android app (Kotlin, no library at runtime, no Google Play Services)
that opens Gladys Assistant in the **system WebView**: the Gladys at home when it
answers, Gladys Plus (`https://plus.gladysassistant.com`) otherwise. Target:
the latest GrapheneOS (Vanadium WebView); minSdk 29, targetSdk 37.

## Commands

```bash
./gradlew testDebugUnitTest            # JVM unit tests (pure logic)
./gradlew lintDebug lintRelease        # Android Lint, warnings are errors
./gradlew assembleDebug                # app/build/outputs/apk/debug/
./gradlew assembleRelease              # R8; signed only with SIGNING_* variables
```

The CI (`.github/workflows/ci.yml`, details in `docs/ci.md`) blocks on:
ktlint and detekt, Android Lint with the stricter `config/lint.xml`, unit
tests, the R8 release build, then `scripts/ci/verify_apk.py` on the APK (no
Google SDK or tracker, permission allow-list, WebView hardening, no
battery-draining API). Run the same gates before pushing:

```bash
scripts/ci/kotlin-quality.sh                                  # ktlint + detekt
./gradlew --init-script config/ci.init.gradle testDebugUnitTest lintDebug lintRelease assembleRelease
python3 -I scripts/ci/verify_apk.py "$(scripts/ci/find-apk.sh)"
```

The APK policy lives in `config/ci.env`: widen an allow-list only with a
comment saying why. CI runs cost quota: push once a day unless asked.

## Architecture

```
app/src/main/kotlin/co/milcent/gladys/
  MainActivity.kt    the only screen: first launch panel, WebView, snapshot, status chip
  Routing.kt         pure: Config, Target, URL helpers, timings, ping answer (JVM tested)
  Probe.kt           GET /api/v1/ping of the Gladys at home, bounded, no redirect
  NetworkWatcher.kt  default network callback, only between onStart and onStop
  Store.kt           SharedPreferences (answers, last page) and the snapshot file
app/src/test/...     RoutingTest
```

## Rules

- **No dependency** at runtime (no AndroidX, no Play Services): platform APIs
  only. `junit` is the only test dependency.
- **No background work**: nothing runs outside onStart..onStop (no service,
  WorkManager, alarm, wake lock). Only INTERNET and ACCESS_NETWORK_STATE.
- **Two origins only** in the WebView: the configured local origin and Gladys
  Plus; everything else opens outside. Gladys Plus: HTTPS, system CAs only.
- **Never wait without information**: every wait shows the chip or a panel.
- The first launch answers are **final** (no settings screen by design).
- WebView lifecycle: `onPause()`/`pauseTimers()` in onStop so that the page
  gets `visibilitychange`; the Gladys front checks its socket on visible.
- Applicationid / namespace `co.milcent.gladys` is **forever** (updates).
- **Versions belong to the Release workflow** (`version.properties`).
  **Changelog** under `## [Unreleased]`. **User-facing text** in English
  (`values/`) and French (`values-fr/`); docs (README.md, docs/fr.md) in sync.
- **Look**: Material 3 by hand on platform views: color roles in
  `res/values*/colors.xml` (dynamic system palettes in `values-v31`), type scale
  and buttons in `themes.xml`. Use the roles, never raw colors in layouts.
- Icon: Gladys logo redrawn in `drawable/gladys_logo.xml` + house badge
  (`ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`).
- Style: Kotlin official style (ktlint `intellij_idea`, 140 columns), comments in
  English explain why. New detekt findings fail CI; `config/detekt-baseline.xml`
  is accepted debt, shrink it, never grow it.
