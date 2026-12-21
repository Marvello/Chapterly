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

## E2E against a local server

`./e2e/run.sh --no-configuration-cache` (from `android/`): fresh SQLite DB with user `t@x.io` and two seeded novels
(`e2e/seed.js`), `next dev` on :3911, then `E2eTest`. Needs the web app's `node_modules` installed.
