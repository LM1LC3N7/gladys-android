# Security policy

## Reporting a vulnerability

Please do **not** report a security problem in a public issue, pull request or
forum post. Report it privately: open the **Security** tab of this repository,
then **Report a vulnerability**.

Include, when you can: the version of the app, of Android (or GrapheneOS) and
of its WebView, what an attacker can do, and the steps to reproduce it.

## Scope

The app loads only two origins (the Gladys at home typed at the first launch,
and `https://plus.gladysassistant.com`); every other link opens in the
browser. Gladys Plus is HTTPS only, with the system certificate authorities
only. Sessions are kept in the app storage, excluded from backups.
