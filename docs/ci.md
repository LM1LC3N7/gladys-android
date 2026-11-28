# Pipeline CI/CD

Objectif : bloquer **tôt et automatiquement** tout ce qui va à l'encontre des
exigences du projet (sécurité, stabilité, aucune dépendance Google, batterie),
en consommant le moins possible de minutes GitHub Actions.

## Vue d'ensemble

| Workflow | Déclencheurs | Durée | Rôle |
|---|---|---|---|
| `ci.yml` | PR, push sur `main`, manuel, appel depuis `release.yml` | ~1 + ~5 min | Porte qualité principale |
| `codeql.yml` | PR vers `main`, hebdo (lundi), manuel | ~8 min | Analyse de sécurité CodeQL (dépôt public uniquement) |
| `smoke.yml` | manuel, appel depuis `release.yml` | ~10 min / API | Test sur émulateur AOSP **sans services Google** |
| `release.yml` | manuel (Actions → Release → patch/minor/major), sur `main` | ~25 min | CI + smoke, version, build sans cache, signature, contrôle de l'APK signé, attestation, release publiée |

Les modifications ne touchant que la doc (`**.md`, `docs/**`) ne déclenchent pas la CI.
Dependabot propose **une PR groupée par mois** (Gradle, Actions) pour limiter les runs.

## Étapes de `ci.yml` (chacune bloque la suivante)

### 1. `fast` (~1 min, échoue avant toute compilation)

| Contrôle | Outil | Ce qui est bloqué |
|---|---|---|
| Syntaxe et expressions des workflows | actionlint 1.7.12 | erreurs de workflow, shell des `run:` |
| Sécurité des workflows | zizmor 1.33.1 | injection de template, actions non épinglées, permissions excessives, `persist-credentials`, cache poisoning |
| Scripts CI | shellcheck, ruff | bugs dans `scripts/ci/` |
| Style Kotlin | ktlint 1.8.0 (conventions officielles Kotlin = style `intellij_idea`, 140 col., `config/ktlint.editorconfig`) | formatage |
| Analyse statique Kotlin | detekt 1.23.8 (`config/detekt.yml`, 0 issue tolérée hors baseline) | complexité, bugs potentiels, exceptions avalées, `println` |

La baseline detekt (`config/detekt-baseline.xml`) liste la dette acceptée à
l'introduction de la CI (identifiée par signature, pas par ligne) : toute
**nouvelle** remarque bloque. La régénérer seulement après correction :
`java -jar "$(scripts/ci/tools.sh detekt)" --input . --config config/detekt.yml --build-upon-default-config --excludes '**/build/**' --baseline config/detekt-baseline.xml --create-baseline`.

### 2. `build` (~5 min)

1. **Contrat projet** : `gradlew` présent ; avertissement si pas de `distributionSha256Sum`
   ou pas de `gradle/verification-metadata.xml`.
2. **Validation du wrapper Gradle** (checksum officiel, via `setup-gradle`).
3. **Gradle** avec le script d'init `config/ci.init.gradle`, qui durcit le build
   **sans modifier les fichiers du projet** :
   - Android Lint : `abortOnError`, **warnings = erreurs**, `checkReleaseBuilds`,
     `checkDependencies`, rapport SARIF, règles de sécurité promues en *fatal*
     (`config/lint.xml` : TLS, WebView, composants exportés, backup, wake locks…).
   - Compilation Kotlin et Java : **warnings = erreurs** (API dépréciées incluses).
   - Tâches : `testDebugUnitTest lintDebug lintRelease assembleRelease` (R8 activé).
4. **Contrôle de l'APK réellement produit** (`scripts/ci/verify_apk.py`), après R8 :

| Domaine | Règle |
|---|---|
| Sans Google | aucune classe, chaîne ou fichier de métadonnées GMS, Firebase, Play Core/Billing, ML Kit, Ads ; aucun `meta-data`/`uses-library` Google ; Safe Browsing désactivé et métriques WebView refusées (`<meta-data>`) ; pas de bloc *dependency info* (chiffré pour Google) |
| Traqueurs | Crashlytics, Sentry, Bugsnag, Facebook, AppsFlyer, Adjust, OneSignal, Amplitude, Mixpanel, Segment, App Center, Datadog… |
| Permissions | uniquement `ALLOWED_PERMISSIONS` (par défaut `INTERNET`) |
| Durcissement | non `debuggable`/`testOnly`, `allowBackup=false`, aucun composant exporté hors lanceur, pas de cleartext global, pas de CA utilisateur hors `debug-overrides` |
| Réseau | `STRICT_TLS_DOMAINS` (Gladys Plus) : `domain-config` HTTPS seul et CA système seules |
| WebView | pas de `addJavascriptInterface`, pas de `SslErrorHandler.proceed`. Analyse de la **valeur réellement passée** (constantes du bytecode) : débogage distant à `true`, accès `file://`/`content://`, contenu mixte autorisé, géolocalisation, pop-ups → bloqué ; valeur calculée → avertissement (sauf débogage distant, sûr car la release est prouvée non `debuggable`) |
| Stabilité / code | pas de chargement de code dynamique, pas de `Runtime.exec`, libs natives alignées 16 Ko |
| Batterie | pas de wake lock, pas d'alarme exacte ou répétée |
| Budget | targetSdk ≥ 36, minSdk ≥ 29, APK ≤ 3 Mio |
| Release | signature v2/v3 valide, `versionName` = tag, empreinte SHA-256 du certificat affichée |

Les rapports (Lint HTML/SARIF, tests, detekt, ktlint) et l'APK non signé sont
publiés en artefacts (7 jours).

## Test sur émulateur (`smoke.yml`)

Sur des images **AOSP `default` (sans Google)**, API 30 et 37 (pas d'image AOSP x86_64 récente en API 29) : installe l'APK
release minifié, le démarre à froid, effectue une rotation, vérifie l'absence de
crash et d'ANR, puis passe l'app en arrière-plan 30 s et vérifie qu'elle **ne
garde rien d'actif** (wake lock, alarme, job, service). La mémoire (PSS) est
consignée dans les artefacts.

> Ce workflow n'a pas pu être exécuté localement (pas de KVM dans
> l'environnement de développement) : il sera validé au premier lancement
> manuel.

## Contrat attendu du projet Android

Tout se règle dans **`config/ci.env`**, sans modifier les workflows :

| Clé | Défaut | Rôle |
|---|---|---|
| `APP_MODULE` / `APK_GLOB` | `app` / `app/build/outputs/apk/release/*.apk` | module et APK release |
| `GRADLE_CHECK_TASKS` | `testDebugUnitTest lintDebug lintRelease assembleRelease` | à adapter si *flavors* |
| `ALLOWED_PERMISSIONS` | `INTERNET ACCESS_NETWORK_STATE` | liste blanche |
| `MIN_TARGET_SDK` / `MIN_MIN_SDK` | 36 / 29 | planchers |
| `MAX_APK_KIB` | 3072 | budget de taille |
| `ALLOWED_EXPORTED` | vide | composants exportés autorisés en plus du lanceur |
| `ALLOW_GLOBAL_CLEARTEXT` | `true` | l'adresse locale (HTTP) est saisie par l'utilisateur ; l'app filtre elle-même les origines |
| `ALLOW_USER_CA` | `true` | CA installée par l'utilisateur acceptée pour le Gladys local |
| `STRICT_TLS_DOMAINS` | `plus.gladysassistant.com` | domaines exigeant HTTPS + CA système |
| `REQUIRE_WEBVIEW_NO_GOOGLE` | `true` | exige Safe Browsing désactivé et MetricsOptOut |
| `ALLOW_JS_INTERFACE` | `false` | autoriser un pont JS → natif |

Toute extension d'une liste blanche doit être justifiée par un commentaire dans `config/ci.env`.

Exigences côté projet :

- Wrapper Gradle commité, avec `distributionSha256Sum`.
- Release : `isMinifyEnabled = true`, `isShrinkResources = true`, signée par Gradle
  uniquement via les variables `SIGNING_*` (workflow Release), et
  `dependenciesInfo { includeInApk = false; includeInBundle = false }`.
- Débogage WebView conditionné au mode debug (`BuildConfig.DEBUG` ou `FLAG_DEBUGGABLE`).
- `@SuppressLint("SetJavaScriptEnabled")` **avec une justification** à l'endroit où le JS est activé.
- Recommandé : `gradle/verification-metadata.xml` (checksums des dépendances) :
  `./gradlew --write-verification-metadata sha256 lintRelease testDebugUnitTest assembleRelease`.

## Lancer les contrôles en local

```bash
scripts/ci/kotlin-quality.sh                         # ktlint + detekt
"$(scripts/ci/tools.sh ktlint)" -F '**/*.kt' '**/*.kts' '!**/build/**'   # auto-formatage
./gradlew --init-script config/ci.init.gradle lintRelease testDebugUnitTest assembleRelease
python3 -I scripts/ci/verify_apk.py "$(scripts/ci/find-apk.sh)"
```

Les outils sont téléchargés dans `.ci-tools/` (ignoré par git) et vérifiés par SHA-256.

## Release

Le processus est décrit dans [release.md](release.md). La CI y ajoute :

1. la CI complète et le test sur émulateur **avant** toute signature ;
2. un build **sans aucun cache** (anti cache poisoning) avec le script d'init CI ;
3. le contrôle de l'APK **signé** (`--signed --expect-version`) : signature v2/v3,
   `versionName` = version publiée, pas de bloc *dependency info* ;
4. une **attestation de provenance SLSA** :
   `gh attestation verify gladys-X.Y.Z.apk -R LM1LC3N7/gladys-android` ;
5. le job tourne dans l'environnement GitHub **`release`** : y déplacer les secrets
   `SIGNING_*` et exiger un relecteur (Settings → Environments) pour qu'aucun
   autre workflow ne puisse les lire ;
6. aucun identifiant git persisté pendant le build : le push du tag passe le
   jeton explicitement.

## Règles de sécurité des workflows

- Actions **épinglées par SHA** (commentaire avec la version) ; binaires téléchargés vérifiés par SHA-256.
- `permissions: {}` au niveau workflow, permissions minimales par job.
- `persist-credentials: false` sur chaque checkout.
- Cache Gradle en lecture seule hors `main` ; **désactivé** pour la release (anti cache poisoning).
- Aucun secret hors du job de release, lui-même rattaché à l'environnement `release`.
- Le push fait par la release (jeton `GITHUB_TOKEN`) ne relance pas la CI : pas de run en double.
- Diagnostic quota : si **tous les jobs échouent en moins de 2 s**, le quota
  Actions est épuisé (ce n'est pas une erreur du code).
