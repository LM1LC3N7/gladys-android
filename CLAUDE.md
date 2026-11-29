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

The CI (`.github/workflows/ci.yml`) runs tests, both lints and the release
build: run them before pushing. Kotlin warnings are errors too.
In the workflows Gradle goes through `scripts/ci/gradle-retry.sh`, which runs it
again only when Maven Central answers HTTP 429 (shared runner IPs get rate
limited); any other failure fails at once.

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
  (`ic_launcher_foreground.xml`) on `@color/ic_launcher_background`: white, very dark
  gray in dark mode (`values-night`), the logo always in its official colors. No
  monochrome layer: themed icons would draw the logo as a one-color silhouette.
- Style: Kotlin official style, comments in English explain why.
