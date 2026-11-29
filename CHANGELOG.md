# Changelog

All notable changes are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[semantic versioning](https://semver.org/).

## [Unreleased]

## [0.2.2] - 2026-11-29

### Changed

- Icon in dark mode: the official Gladys logo keeps its colors on a very dark gray
  background instead of white, and the themed (one-color) icon is gone, as the
  official Gladys icons have none.

## [0.2.1] - 2026-11-29

### Fixed

- Themed icon (Android 13+, dark mode): the logo no longer merges into a blob. Its
  inner ring and outer arc are drawn apart, and a gap is cut around the house
  badge, as on the color icon (reported on the forum).
- The app closed when the WebView page renderer crashed: the snapshot saved while
  relaunching ran on a stopped thread. The relaunch now skips the destroyed
  WebView, says what happened, and stops after two crashes within a minute
  (retry button) instead of looping.

## [0.2.0] - 2026-11-29

### Added

- First launch: Gladys at home (address, `http://gladys.local` of GladysOS suggested) and
  Gladys Plus subscription, asked once; the Gladys Plus page when neither.
- Gladys at home when it answers `GET /api/v1/ping` on Wi-Fi, Ethernet or a VPN
  (1.5 s at most), Gladys Plus otherwise; automatic switch when the network
  changes while the app is on screen.
- The last page seen shown at once on launch, the page reopened at the same
  path, a status message during every wait, retries with a growing delay.
- Material 3 look without a library: dynamic colors of the system on Android
  12+, light and dark themes, system splash screen, full width rounded buttons,
  outlined text field, status shown like a snackbar.
- On login pages, a banner says which Gladys it is (home, with its address, or
  Gladys Plus) and so which account to use.
- Right after the first login at home, the Gladys Plus login is opened once
  (*Last step*, or *Later*), then the choice is automatic again.
- Password managers fill the login forms: Android autofill on the WebView for
  HTTPS, and for the Gladys at home in HTTP (which Chromium never offers to
  autofill) a native form they fill, opened at once on its login page and
  typed into it by the app; the form exists only while shown, so that it never
  hides the page of Gladys Plus from password managers. Material 3 login
  screen: icons, show password, "Logging in…" until Gladys answers, refusal
  shown in the form.
- User agent ending with `GladysAndroid/<version>`.
- Per-app language in the Android 13+ settings (English, French; new
  translations are listed by themselves).
- Back never returns to a login page nor to "/", which left an empty dashboard
  without a session.
- Icon: the Gladys Assistant logo with a small house badge (themed icon too).
- System WebView only, no Google Play Services, no library; English and French.
