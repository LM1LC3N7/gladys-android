# Gladys for Android

*[Version française](docs/fr.md)*

A very small Android app (about 70 KB) that opens
[Gladys Assistant](https://gladysassistant.com): **from home** when your Gladys
answers on your network (`http://gladys.lan` for example), and through
**[Gladys Plus](https://gladysassistant.com/plus/)** everywhere else. Unofficial.

- **No Google Play Services**, no library: only Android itself and its system
  WebView. Made for [GrapheneOS](https://grapheneos.org) (Vanadium WebView),
  works on any Android 10 or newer.
- **No battery use when closed**: no background service, no scheduled job, no
  polling. The network is only looked at while the app is on screen.
- **Recognizable**: the WebView user agent ends with `GladysAndroid/<version>`,
  so Gladys and Gladys Plus can tell this app from a browser.
- **Two permissions**: Internet and network state. No location (the Wi-Fi name
  is never read), no notifications, nothing sent to anyone but your Gladys.
- **Looks like Android**: Material 3, with the colors of your wallpaper on
  Android 12+ (Material You), light and dark themes, the system splash screen.
  The icon is the Gladys logo with a small house badge, so that it is not
  mistaken for the Gladys web app. The logo keeps its official colors; in dark
  mode its white background turns very dark gray.

## How it works

**First launch**, two questions, asked once:

1. Do you run Gladys at home? If yes, its address (suggested:
   `http://gladys.local`, the name GladysOS announces on the network; any other
   name or IP works, `http://gladys.lan` for example).
2. Are you subscribed to Gladys Plus? Without Gladys at home nor Gladys Plus,
   the app opens the Gladys Plus page and asks again on the next launch.

The answers never change. To start over: Android settings, Apps, Gladys,
Storage, *Clear storage* (or reinstall the app).

**Every launch:**

- the last page seen is shown at once (a picture of it, touches blocked), while
  Gladys loads underneath; it fades out as soon as the real page is drawn;
- on Wi-Fi, Ethernet or a VPN, the app asks your Gladys at home
  (`GET /api/v1/ping`, at most 1.5 s, redirects not followed so that a captive
  portal is not taken for Gladys). It answers: Gladys from home. It does not:
  Gladys Plus. On mobile data alone, Gladys Plus straight away;
- the page you were on (`/dashboard/2`...) is reopened, at home or through
  Gladys Plus;
- a small message at the bottom always says what is going on (looking for
  Gladys at home, opening, switching, no network, retrying).

**While the app is on screen**, a change of network (you leave home, you come
back) switches between Gladys at home and Gladys Plus by itself.

**Back in the app after a while**, the page is told that it was hidden and is
visible again: the Gladys interface then checks its connection to Gladys (or to
Gladys Plus), and reconnects it before sending any command, so that turning on
a light right after coming back works.

You log in once at home and once on Gladys Plus: they are two separate sites
with their own sessions and accounts, both kept by the app. On a login page, a
banner says which one it is (your Gladys at home, with its address, or Gladys
Plus) and so which account to use. Right after your first login at home, the
app opens the Gladys Plus login (*Last step*, or *Later*), so that Gladys also
works away from home without a surprise; then everything is automatic again.
Password managers (1Password, Bitwarden...) fill these forms through the
autofill service of Android on Gladys Plus (HTTPS). The WebView never offers an
HTTP page (`http://gladys.lan`) to them, so the login page of the Gladys at
home in HTTP opens a native form that they fill, which the app types into the
page and sends (nothing is kept), then shows *Logging in…* until Gladys answers
(a refusal is shown in the form). *Use the Gladys page* closes it; the banner
button opens it again. Chromium only offers HTTPS pages with a valid
certificate to password managers: with HTTPS at home, the page itself is filled.

**Language**: English or French, following the phone. On Android 13+, Settings,
Apps, Gladys, Language sets it for this app only. The language of the Gladys
interface itself is the one of your Gladys account.

**Back button**: goes back in Gladys, never to a login page nor to the root
page (which only redirects); otherwise the app goes to the background without
closing, so the next opening is immediate.

## Limits

- The address at home must be the root of Gladys (`http://host[:port]`), in
  HTTP or in HTTPS with a certificate the phone trusts (a CA you installed on
  the phone is accepted for it, never for Gladys Plus).
- `gladys.local` is found through mDNS: if your phone or network does not
  resolve it, type the IP address of your Gladys instead.
- If your home Wi-Fi has no Internet access, Android may keep mobile data as
  its network and the app then uses Gladys Plus.
- Links to other sites, downloads and Gladys integrations that log in elsewhere
  (OAuth) open in your browser.

## Install

With [Obtainium](https://github.com/ImranR98/Obtainium): add the app from
`https://github.com/LM1LC3N7/gladys-android`. It installs the APK of the latest
[release](https://github.com/LM1LC3N7/gladys-android/releases) and tells you
about updates. Each release also carries the SHA-256 of its APK.

## Build

JDK 17+ and the Android SDK (platform 37):

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug   # app/build/outputs/apk/debug/
./gradlew assembleRelease                              # unsigned without the signing variables
```

Releases: [docs/release.md](docs/release.md).

## License

[Apache-2.0](LICENSE). Gladys Assistant and Gladys Plus belong to the Gladys
Assistant project; this app is not affiliated with it. The icon is derived from
the Gladys Assistant logo: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
