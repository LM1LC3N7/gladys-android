# TODO

- Test on a real GrapheneOS phone: home Wi-Fi, leaving home while the app is
  open, coming back after a few minutes and turning on a light right away.
- Publish on the Gladys forum once the first release is out.
- F-Droid: reproducible build check, metadata (fastlane folder, screenshots).
- More languages (one `res/values-xx/strings.xml` each).
- `gladys.local` (mDNS): check it resolves on GrapheneOS; otherwise resolve it
  with NsdManager in the probe and the WebView.
- Home Wi-Fi without Internet: Android keeps mobile data as the default
  network; also ask a Wi-Fi network (`requestNetwork`) while on screen?
