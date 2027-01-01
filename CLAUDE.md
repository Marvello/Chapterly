# CLAUDE.md

Chapterly: self-hosted web-novel → EPUB manager. Worker scrapes with WebToEpub's parsers (headless, jsdom)
and writes EPUBs into the Audiobookshelf library; the Next.js web UI only reads the DB and records intents.
README.md has the full setup, env vars and CLI.

## Layout / commands
- `shared/db.js` is the only module with SQL; schema changes = a new numbered file in `shared/migrations/`.
  `web/lib/db.ts` holds the TypeScript row types — keep them in sync with new columns.
- `worker/` scraper + scheduler + CLI (`node cli.js …`); `web/` Next.js UI (see `web/AGENTS.md`).
- `pnpm test` at the root runs worker tests (offline mock site, full pipeline) + web vitest.
  Web type-check: `cd web && pnpm exec tsc --noEmit`.
- Sign-in (`web/components/LoginForm.tsx`): the SSO button follows common-tech `tech-standard/sso-loading-state.md`
  (spinner + "Redirecting to <IdP>…", both buttons disabled, reset on `pageshow` and on a `signIn` error).
- Dependency holds (2026-10-05): `@zip.js/zip.js` stays `~2.7` (WebToEpub pins it; 2.23 drops
  `dist/zip-no-worker.min.js`); eslint 9 (eslint-config-next's eslint-plugin-react crashes on 10); TypeScript 6
  (typescript-eslint supports <6.1). `braces` advisory (lint-only, via eslint-config-next) has no patched release; same for `minimatch` <11 (GHSA-g3hv-75wg-m249, via eslint 9 + plugins — v11 changes exports, so no override).

## Scheduling and retries (worker/src/worker.js)
- Worker ticks every `CHAPTERLY_TICK_MIN`; `isDue` decides. A novel is due on "check now", its interval
  (`check_interval_min`, default daily), a failed chapter's `retry_at`, or a failed check's `check_retry_at`.
  While `check_retry_at` is pending, chapter retries wait for it (site down → no TOC fetch every tick).
- Backoff for both chapters and whole checks: `RETRY_BASE_MIN × 2^(n-1)` (1h, 2h, 4h…), capped at 7 days.
  Chapters give up after `CHAPTERLY_MAX_ATTEMPTS` (retry_at cleared); whole checks never give up (the interval
  takes over once the wait is longer). An interrupted check (worker stopped mid-check) counts as a failed check:
  resumed at once the first time, backed off if it's interrupted again.
- `web/lib/view.ts nextCheckAt` mirrors `isDue` for display — change both together.
- Heartbeat: `worker_status.seen_at`, stamped every tick and per chapter; the novel page warns when it's older
  than 3 ticks (min 10 min; web reads `CHAPTERLY_TICK_MIN` too, so set it on both if you change it).
- Per-request timeout `CHAPTERLY_FETCH_TIMEOUT_SEC` (default 120; got-scraping's own default is 60).

## Deploy
Runs on the homelab k3s cluster (`nuc-k3s`, NUC VM; was the turing Pi cluster until 2026-11-22) from the CI-built ghcr images; worker + web share one pod and one
SQLite volume. Deploy/update steps: `../common-tech/memory/homeserver/app-chapterly.md`.
- Telegram alerts: one per pipeline. Every Woodpecker workflow ends with a `result` step (writes a result line to the shared volume `woodpecker-notify`); `ok.yaml` runs only when all of them passed, and `notify.yaml` runs last and sends one message (global secrets `telegram_token`, `telegram_chat_id`, `telegram_thread_id`; no image filter, which Woodpecker applies only to plugin steps; `failure: ignore`, so a Telegram outage never fails a build). A new workflow needs a `result` step, an entry in `depends_on` of `ok.yaml` and `notify.yaml`, and its triggers in `ok.yaml`.
- CI = Woodpecker on the tower (`.woodpecker/image.yaml`, `http://ci.turing.lan`; GitHub Actions removed 2026-12-16;
  tower off 20:00–07:00): tests, then both images built amd64 + arm64 (QEMU) and tagged `latest` + `sha-<short commit>`
  (v* tag → `X.Y.Z`) only if tests passed. Repo needs Trusted → Volumes + secret `ghcr_token`. The cluster runs `:latest`
  and updates by `rollout restart`; to roll back, point the deployment at a known-good `:sha-…` tag.
- WebToEpub is pinned ONCE, `ARG WEBTOEPUB_REF` in `worker/Dockerfile`; `worker/setup.sh` (CI + local) reads
  it, so tests run against what ships. Bump it there, re-run `worker/setup.sh`, test, commit.
- k8s manifest (`../common-tech/homeserver/k8s/chapterly/`): worker gets only `TZ`/`CHAPTERLY_*` (no auth secrets), memory
  limits + `--max-old-space-size` below the worker's limit, web sets `TRUST_CF_HEADER=1` (Cloudflare tunnel).

## Library + reader (web/app/_reader, web/lib/reader)
- `/` is one client-rendered page (`/read` redirects there): three tabs (`lib/reader/tabs.ts`; Reading = `/`, the home;
  `?tab=library`; `?tab=account`) plus the novel and reading views (`?novel=`, `&chapter=`). Views switch by
  query string via `history.pushState` so the service worker (`public/sw.js`) can cache it as one shell.
  The library renders from the phone's cached `/api/reader/library` (full rows + progress) and hides
  server-only parts (add, check status, Manage link) while `lib/reader/online.ts` says the server
  is unreachable (no network, or the last sync failed with a network error/timeout or a gateway
  502/503/504/530, `online.ts unreachable`). The SW likewise serves the cached shell for any non-ok, non-redirect
  answer to `/` (a Cloudflare 5xx while the home server is down). Layout choice is
  per-device (`viewPref.ts`, localStorage); the novel management page `/novels/[id]` stays server-rendered. Chapters live in IndexedDB (`lib/reader/idb.ts`), not
  the SW cache. That DB is per device, not per user: sign-out (`components/SignOutButton.tsx`) deletes it first.
  Connections close on `versionchange`; a blocked upgrade rejects with `IdbBlockedError` (shown as a notice).
  `client.ts runSync`: one sync at a time; calls during a run share one follow-up run (full if any wanted full). Logic is pure and tested: `progress.ts` (forward-only rules; "behind" = an earlier chapter),
  `plan.ts` (what to keep offline), `scroll.ts`, `sync.ts` (outbox flush + downloads; re-fetches a TOC when its length ≠ `chapters_fetched`; ReadingView/NovelView apply the same check, else a chapter missing from a stale TOC renders blank; in-memory
  store tests), `label.ts` (chapter label: title, else `Chapter idx+1` — idx is 0-based),
  `settings.ts` (useSyncExternalStore store; server renders defaults).
- API: `app/api/reader/*` are thin wrappers over `lib/reader/api.ts`. Signed-out `/api/*` gets 401 JSON
  (`lib/proxyRules.ts`). `PUT /progress` requires JSON + same Origin (CSRF) + `uid` = the session's user: outbox entries are
  stamped when queued from the page-readable `chapterly-uid` cookie (set by `GET /library`, deleted by `signOutAction`), so
  progress written during/after a sign-out is refused (400 → dropped) instead of landing on the next account.
- Reader scrolling (`ReadingView`): browser scroll anchoring is off; the view holds the spot itself across appends
  (`anchor`) and viewport width changes (rotation: last scroll spot restored on resize). `blocks.ts appendBlock` trims
  past `MAX_BLOCKS` only chapters scrolled off the top, else short chapters slide the page (and progress) to the novel's end.
- Every rule applied to chapter HTML (DOMPurify, dropping the site's repeated "Chapter N" heading, …) lives in
  ONE function, `clean()`: `worker/src/clean.js` + its web copy `web/lib/clean.ts` (parity test). Never clean
  elsewhere (not in the EPUB packer, not at render). `chapters.html_clean` = the `CLEAN_VERSION` a row was
  cleaned with. Changing a rule → bump `CLEAN_VERSION` in `clean.js` and `web/lib/cleanVersion.ts`: stale rows
  are re-cleaned on the next reader read / EPUB build, and phones drop cached chapters (IndexedDB version).
- Look: warm paper/charcoal tokens + amber accent in `globals.css` (all text pairs ≥4.5:1 — re-check if you change
  them), Literata as `font-serif` (`layout.tsx` → `--font-literata`). Reader settings add font, width and a
  "system" theme that is pure CSS (uses the page tokens). Tabs: `components/TabBar.tsx` is one nav, a fixed bottom bar on phones and header links from `sm` (pages showing it
  need bottom padding; the three tab pages share one container class, `tabs.ts TAB_PAGE`, so width + padding match and the header doesn't jump); hidden in the novel/reading views; a novel's back bar returns to the tab it was opened from (`lastTab`).
  Reading home (`ReadingHome.tsx`, order = `view.ts readingList`: started novels, those with more to read first, then caught up, each newest-read first;
  "more to read" = `hasMoreToRead`: unread chapters, or the newest chapter open but not read to its end. The end is recorded as
  fraction 1 when the reader is scrolled to the page bottom (`scroll.ts positionFromScroll atEnd`); progress saved before
  `FINISH_SIGNAL_SINCE` has no such signal and counts as finished. The lists come from `useLibrary`: the cached library with this device's unsent progress applied
  (`progress.ts withPending`, unread recounted from the cached toc), so they're right offline and before a sync lands; leaving the
  reader re-reads them and syncs (`ReadingView onLeave` → `ReaderApp left`). Top one is the hero card, with `readProgress` as bar + percent; ✕ = `hideFromShelfAction`: stores the current `read_at` in
  `reading_progress.shelf_hidden_read_at`, migration 010; hidden while `read_at` equals it, so reading further brings it back; progress kept).
  Account tab (`AccountView.tsx` ← `GET /api/reader/account`, cached in localStorage by `lib/reader/account.ts`, cleared on sign-out):
  name, email, sign-in methods, version (`CHAPTERLY_VERSION` = `GIT_SHA` build arg, set by CI), worker heartbeat, sign out; plus two
  completeness rows from the phone's own data: "On server" (`view.ts fetchBacklog` over the cached library) and "On this phone"
  (`sync.ts offlineStatus` = `plan.ts offlineCount` per novel, same range `planCache` downloads; + `navigator.storage.estimate`).
  Library: `Cover` (hashed-hue placeholder),
  posters default on phones (`viewPref.ts`), add form behind "+", "Check all" (`checkAllAction` → `requestCheckAll`: active novels, minus completed + fully fetched like `isDue`). Novel view opens scrolled to the current chapter, so its
  "Library" back bar is sticky; its header links to the online-only manage page `/novels/[id]`; both list chapters by (`idx, id`), newest first by
  default (`OrderToggle`; per-device cookie `chapterly-chapter-order` so the server-rendered manage page reads it too).
- Adding a novel: `db.js findNovelByUrl`/`addNovel` match URLs ignoring `www.`, trailing slash and scheme (stored as entered).
- Per-novel `novels.epub_enabled` gates the EPUB build and the Audiobookshelf rescan.
- Browser-automation testing: the automation tab is hidden, so IntersectionObserver/timers only run while it
  renders — drive it with real scroll input + screenshots.
  Phone width: the extension can't resize the window and the app refuses framing, so use headless Chrome over CDP
  (`Emulation.setDeviceMetricsOverride`), signing in via `POST /api/auth/callback/credentials` with the csrf token.
  Headless Chrome reload-loops under `next dev` (HMR) and the library never syncs: use `next build && next start`.

## Android app (android/)
- Native Kotlin/Compose (`com.chapterly.app`), own Gradle build. Build/test from `android/`:
  `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=$HOME/Android/Sdk ./gradlew testProductionDebugUnitTest assembleProductionDebug --no-configuration-cache`.
  Plan + phase status: `common-tech/tasks/chapterly/todo.md`.
- Flavors `production` (`com.chapterly.app`) and `beta` (`com.chapterly.app.beta`): own version in `version.properties`, own
  Zealot channel and fastlane lane, same signing key.
- `ChapterlyApp` holds the one store and cookie jar the screens, `BackgroundSync` and the widget share; never build a second one.
  Every sync and the sign-out wipe take `ReaderStore.syncLock`. `BackgroundSync` (WorkManager, 4 h, needs network) syncs, notifies
  about new chapters in novels on the Reading tab and about app updates; cancelled on sign-out. Full syncs log to `SyncLog.kt` (Account → Sync history).
- Session cookies are saved encrypted (`data/CookieVault.kt`, Android Keystore key); unreadable = signed out, never saved in clear.
- `update/Updater.kt`: newest release of this app ID in the flavor's Zealot channel, same-origin https URL only. Zealot's version name is
  `release_version` (`version` is its upload counter). Keys come from the environment fastlane sets: a plain Gradle build never checks.
- CI: `.woodpecker/android.yaml` (unit tests + debug build; needs Trusted → Volumes).
- Talks to the web server's own endpoints (no separate API). Auth = Auth.js cookies in `net/PersistentCookieJar`
  (only persistent cookies saved; name-agnostic, so `authjs.*` vs `__Secure-authjs.*` doesn't matter). Sign-in success is
  always decided by `GET /api/auth/session`, never by status code. Login options come from public `GET /api/auth/config`
  (`{ passwordLogin, oidcName }`); the server address must be https.
- OIDC runs in the browser's Auth Tab (`openAuthTab`), never a WebView: a WebView signs passkeys with an `android:apk-key-hash`
  origin, which authentik refuses. The app posts `/api/auth/signin/oidc` itself (state + PKCE cookies stay in its jar), opens the IdP,
  gets the `/api/auth/callback/oidc?…` address back and requests it itself, then asks `/api/auth/session`. The browser hands that
  address only to apps in `web/public/.well-known/assetlinks.json` (release key, public in `PUBLIC_PATHS`), so debug-signed builds
  can't finish SSO. A 401 from `/api/reader/*` (`SignedOutInterceptor`) clears the jar → login.
- Manage actions for the app are JSON routes over `web/lib/reader/manage.ts` (same validation + db.js calls as `app/actions.ts`;
  change both together): `POST /api/reader/novels` (add), `POST|DELETE|GET /api/reader/novels/[id]` (`{action, value?}`: check,
  retry, pause, resume, interval, series, epub, hide; delete; failing chapters), `POST /api/reader/check-all`. Every state change
  goes through `api.ts csrfRefusal` (JSON + `Origin` = AUTH_URL origin), so the app sends `Origin: <server address>`: the address
  typed into the app must be the AUTH_URL origin. `GET /account` also returns `cleanVersion`; the app drops its cached chapters when it changes.
- Code map: `reader/` = pure ports of `web/lib/reader` + `web/lib/view.ts` (Progress.kt ↔ progress.ts + plan.ts, View.kt ↔ view.ts,
  Sync.kt ↔ sync.ts + fetchChapter.ts; tests reuse the web cases — change both sides together), `data/SqliteStore.kt` = the IndexedDB
  equivalent (platform SQLite, one DB per device, deleted on sign-out), `ui/` = Compose screens (Shell = in-app back stack + bottom tabs).
- Reader: a LazyColumn of paragraphs (`AnnotatedString.fromHtml`, after `stripHidden` drops inline `display:none` — Android's HTML
  parser ignores CSS). Position = top paragraph + share scrolled off ÷ paragraph count, so fractions are per paragraph, not pixels.
  Rotation keeps state (`configChanges` in the manifest).
- Layout: check at 360 dp and large font. Rows of buttons or labels use `FlowRow` (a `Row` squeezes the last child to one letter per
  line; `NarrowScreenTest` guards this). `Theme.kt` sets the default line height in `em` via `ProvideTextStyle`, never in the
  typography: text field labels crash on mixed em/sp. Layout tests need `@GraphicsMode(NATIVE)`, else text has no real width.
- Tests: `./gradlew testProductionDebugUnitTest` (JVM + Robolectric, no emulator; this host has no KVM). `android/e2e/run.sh` seeds a scratch DB,
  starts `next dev` on :3911 and runs `E2eTest` against it (sync, progress, every manage action, screens); skipped without `CHAPTERLY_E2E_URL`.
