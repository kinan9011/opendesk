# opendesk for Android

Kotlin and Jetpack Compose app (`de.swovo.opendesk`, minSdk 28, target 36). It talks to the
same public API as the web app and the iPhone app; `contracts/native.md` is the contract
(client header, device platform, push, App Links, human check). This is the platform
foundation: the build, the brand theme and the adaptive shell. Sign-in, stores and screens
arrive in later waves.

## Build

JDK 17 and the Android SDK (platform 36, build-tools 36.0.0). The Gradle wrapper is checked
in (Gradle 9.9.2); after the first run it works offline.

```sh
cd android
export ANDROID_HOME=~/Android/Sdk          # or local.properties: sdk.dir=…
./gradlew assembleDebug lint testDebugUnitTest
```

The same command is the `Android` job in CI (`.github/workflows/android.yml`, part of the
required `CI status` check) and the `android` area of `pnpm qa` (`qa/README.md`).

Where the home directory is read-only, `ROBOLECTRIC_REPO` names a writable directory for the
Android jar Robolectric downloads on its first run.

## What is here

- `ui/theme`: palette, type and theme. Colours are `brand/tokens.css` and the web theme
  (`web/src/styles/app.css`), kept identical by `TokensParityTest`; Geist and Geist Mono are
  the iPhone app's font files (SIL OFL, `assets/licenses`).
- `ui/shell`: the adaptive shell. The window width class chooses the navigation: a bottom bar
  under 600 dp, a rail from 600 dp, a permanent 240 dp drawer from 840 dp (`--pane-nav`).
  `NavLayoutTest` and `AppShellTest` cover the three.
- `ui/turnstile`: the human check, Turnstile in a WebView (`contracts/native.md` "Human check on
  Android").
- Manifest: no cleartext traffic, no backup of app data, every component's `exported` set, no
  orientation lock (the app resizes with the window), WebView debugging never enabled.

## Release and Google Play

A `v*` tag builds a signed bundle and uploads it to the internal track, when these repository
secrets exist (otherwise the job passes and says which are missing):

| secret | what |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | the upload keystore, base64 |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | its passwords and key alias |
| `PLAY_SERVICE_ACCOUNT_JSON` | a Play Console service account key with release rights for the app |

The version code is the workflow run number and the version name the tag without its `v`.
Locally, a release is signed only when `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` are all set; otherwise `bundleRelease` is
unsigned. Google Play needs the app created in the Play Console and a first bundle uploaded by
hand before the API can publish to it.

For the Cloud, set the repository variables `ANDROID_APP_PACKAGE` (`de.swovo.opendesk`) and
`ANDROID_APP_FINGERPRINTS` (the SHA-256 fingerprints of the upload key and of Play's app
signing key) so the Pages build writes `/.well-known/assetlinks.json`; and
`FCM_SERVICE_ACCOUNT` on the API for push. Self-hosted instances set the same variables.
Nothing here has a default: the fingerprints belong to whoever signs the app.
