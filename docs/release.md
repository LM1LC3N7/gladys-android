# Releases

*Français plus bas.*

Releases are cut by the **Release** workflow only (Actions, Release, Run
workflow, patch / minor / major). It bumps `version.properties`, moves the
`## [Unreleased]` part of `CHANGELOG.md` under the new version, tests, lints,
builds and signs the APK, pushes the `vX.Y.Z` tag and publishes the GitHub
Release with `gladys-X.Y.Z.apk` and its `.sha256`. Obtainium reads that release.

## Signing key, once

The key signs every update: **keep it and its passwords safe**. An APK signed
with another key cannot update the installed app (the user would have to
uninstall it, losing the sessions).

```bash
keytool -genkeypair -v -keystore gladys-release.jks -alias gladys \
  -keyalg RSA -keysize 4096 -validity 36500
base64 -w0 gladys-release.jks > gladys-release.jks.b64
```

Then in GitHub, Settings, Secrets and variables, Actions, add:

| Secret | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | content of `gladys-release.jks.b64` |
| `SIGNING_STORE_PASSWORD` | keystore password |
| `SIGNING_KEY_ALIAS` | `gladys` |
| `SIGNING_KEY_PASSWORD` | key password |

Better: create the **`release` environment** (Settings, Environments) with a
required reviewer and store the four secrets there instead: only the release
job can read them.

Before signing, the workflow runs the whole CI and the emulator smoke test,
builds without any cache, then checks the signed APK (signature, version, no
Google). Each APK carries a build provenance attestation:
`gh attestation verify gladys-X.Y.Z.apk -R LM1LC3N7/gladys-android`.

Delete `gladys-release.jks.b64` afterwards and keep `gladys-release.jks` in a
backup (password manager, offline storage). Never commit it (`.gitignore`
excludes `*.jks`).

---

# Publier une version

Les versions sont publiées uniquement par le workflow **Release** (Actions,
Release, Run workflow, patch / minor / major). Il incrémente
`version.properties`, déplace la partie `## [Unreleased]` de `CHANGELOG.md` sous
la nouvelle version, teste, analyse, compile et signe l'APK, pousse l'étiquette
`vX.Y.Z` et publie la Release GitHub avec `gladys-X.Y.Z.apk` et son `.sha256`.
Obtainium lit cette Release.

## Clé de signature, une seule fois

La clé signe toutes les mises à jour : **conservez-la, ainsi que ses mots de
passe**. Un APK signé avec une autre clé ne peut pas mettre à jour l'application
installée (il faudrait la désinstaller, et perdre les sessions).

Créez-la avec les commandes ci-dessus, puis ajoutez les quatre secrets du
tableau dans GitHub (Settings, Secrets and variables, Actions), ou mieux dans
l'environnement **`release`** (Settings, Environments) avec un relecteur
obligatoire : seul le job de publication peut alors les lire.

Avant de signer, le workflow exécute toute la CI et le test sur émulateur,
compile sans cache, puis contrôle l'APK signé (signature, version, absence de
Google). Chaque APK est accompagné d'une attestation de provenance :
`gh attestation verify gladys-X.Y.Z.apk -R LM1LC3N7/gladys-android`. Supprimez
ensuite le fichier `.b64` et gardez `gladys-release.jks` en lieu sûr ; ne le
committez jamais.
