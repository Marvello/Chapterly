#!/usr/bin/env bash
# Fresh DB + `next dev` on :3911 (AUTH_URL = its own origin, for the CSRF check), then the E2E tests, then stop.
set -euo pipefail
cd "$(dirname "$0")/../.."
dir=$(mktemp -d)
export CHAPTERLY_DB=$dir/e2e.db
echo 'Testpass-123!x' | (cd worker && node cli.js user:create t@x.io Tess) >/dev/null
node android/e2e/seed.js >/dev/null
(cd web && AUTH_SECRET=$(openssl rand -base64 32) AUTH_URL=http://localhost:3911 exec pnpm exec next dev -p 3911 >"$dir/web.log" 2>&1) &
web=$!
trap 'kill $web 2>/dev/null; pkill -f "next dev -p 3911" 2>/dev/null; rm -rf "$dir"' EXIT
for _ in $(seq 60); do curl -sf localhost:3911/api/health >/dev/null && break; sleep 2; done
cd android && CHAPTERLY_E2E_URL=http://localhost:3911/ ./gradlew testProductionDebugUnitTest --tests '*E2eTest*' "$@"
