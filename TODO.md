# TODO

- Test on a real GrapheneOS phone: home Wi-Fi, leaving home while the app is
  open, coming back after a few minutes and turning on a light right away.
- Publish on the Gladys forum once the first release is out.
- CI: run the emulator smoke test once by hand (Actions, Smoke test) to
  validate it; it could not run where it was written (no KVM).
- CI: add `gradle/verification-metadata.xml` (dependency checksums):
  `./gradlew --write-verification-metadata sha256 testDebugUnitTest lintDebug lintRelease assembleRelease`.
- Shrink `config/detekt-baseline.xml`: `MainActivity` (31 functions,
  `open()` too complex, `showPanel()` with 7 parameters), magic `4` in
  `Timing.retryDelay`.
- F-Droid: reproducible build check, metadata (fastlane folder, screenshots).
- Home Wi-Fi without Internet: Android keeps mobile data as the default
  network; also ask a Wi-Fi network (`requestNetwork`) while on screen?
