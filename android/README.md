# Chapterly for Android

Native Kotlin/Compose client for a Chapterly server: Reading, Library and Account tabs, the novel page, the reader and the
manage screen, with offline reading (chapters, library and unsent progress kept on the phone, synced on open and when the
network returns). Same rules as the web reader; see `../CLAUDE.md` "Android app".

## Build

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=$HOME/Android/Sdk
./gradlew testProductionDebugUnitTest assembleProductionDebug --no-configuration-cache   # APK: app/build/outputs/apk/production/debug/app-production-debug.apk
```

Gradle runs on JDK 27 (`gradle/gradle-daemon-jvm.properties`) and downloads it if missing; `JAVA_HOME` only has to start the
wrapper. The app compiles to Java 11. Change version: `./gradlew updateDaemonJvm --jvm-version=N` + the image in `.woodpecker/android.yaml`.

## Use

1. Install the APK, enter the server address (https only). It must be the server's `AUTH_URL` origin, or progress and
   manage actions are refused (403, CSRF check).
2. Sign in with password or SSO (the SSO page opens inside the app).

## Updates, background sync, widget

- A fastlane-built app checks its Zealot channel when opened (at most every 6 hours) and offers the update; "Not now" hides that
  version, Account → "App update available" brings it back. Versions before the updater need one manual install.
- Every 4 hours, app closed or not, new chapters are downloaded and announced. If they come late, use Account → "Allow background sync".
- Optional `CHAPTERLY_SERVER_URL` in `local.properties` pre-fills the server address.
- Widget "Continue reading": the Reading tab's top novel.

## Release to Zealot

Same flow as vitalix (`fastlane android beta|production bump:patch|minor|major`, or `make beta` / `make production`): runs the tests, bumps
`version.properties`, builds the signed release APK, uploads to Zealot with the changelog (android/ commits since
the last `bump <flavor> to` commit), then commits the bump. One-time setup on the release machine:

1. `bundle install` (Ruby + bundler; `fastlane-plugin-zealot`).
2. A Chapterly app in Zealot with a beta and a production channel; `fastlane/.env` needs `ZEALOT_ENDPOINT`, `ZEALOT_TOKEN`,
   `ZEALOT_BETA_CHANNEL_KEY` and `ZEALOT_PROD_CHANNEL_KEY`.
3. A release keystore, kept out of git and backed up (every update must be signed with it):
   `keytool -genkeypair -keystore chapterly-release.keystore -alias chapterly -keyalg RSA -keysize 4096 -validity 10000`,
   then `CHAPTERLY_STORE_FILE`, `CHAPTERLY_STORE_PASSWORD`, `CHAPTERLY_KEY_ALIAS`, `CHAPTERLY_KEY_PASSWORD` in `local.properties`.

## E2E against a local server

`./e2e/run.sh --no-configuration-cache` (from `android/`): fresh SQLite DB with user `t@x.io` and two seeded novels
(`e2e/seed.js`), `next dev` on :3911, then `E2eTest`. Needs the web app's `node_modules` installed.
