# Chapterly for Android

Native Kotlin/Compose client for a Chapterly server: Reading, Library and Account tabs, the novel page, the reader and the
manage screen, with offline reading (chapters, library and unsent progress kept on the phone, synced on open and when the
network returns). Same rules as the web reader; see `../CLAUDE.md` "Android app".

## Build

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=$HOME/Android/Sdk
./gradlew testDebugUnitTest assembleDebug --no-configuration-cache   # APK: app/build/outputs/apk/debug/app-debug.apk
```

## Use

1. Install the APK, enter the server address (https only). It must be the server's `AUTH_URL` origin, or progress and
   manage actions are refused (403, CSRF check).
2. Sign in with password or SSO (the SSO page opens inside the app).

## Release to Zealot

Same flow as vitalix (`fastlane android release bump:patch|minor|major`, or `make release`): runs the tests, bumps
`version.properties`, builds the signed `assembleRelease`, uploads to Zealot with the changelog (android/ commits since
the last `bump android to` commit), then commits the bump. One-time setup on the release machine:

1. `bundle install` (Ruby + bundler; `fastlane-plugin-zealot`).
2. A Chapterly app + channel in Zealot; its channel key goes into `fastlane/.env` with `ZEALOT_ENDPOINT` and `ZEALOT_TOKEN`.
3. A release keystore, kept out of git and backed up (every update must be signed with it):
   `keytool -genkeypair -keystore chapterly-release.keystore -alias chapterly -keyalg RSA -keysize 4096 -validity 10000`,
   then `CHAPTERLY_STORE_FILE`, `CHAPTERLY_STORE_PASSWORD`, `CHAPTERLY_KEY_ALIAS`, `CHAPTERLY_KEY_PASSWORD` in `local.properties`.

## E2E against a local server

`./e2e/run.sh --no-configuration-cache` (from `android/`): fresh SQLite DB with user `t@x.io` and two seeded novels
(`e2e/seed.js`), `next dev` on :3911, then `E2eTest`. Needs the web app's `node_modules` installed.
