#!/usr/bin/env bash
# Builds the web app against the local Supabase stub, starts both, runs the browser test.
#   Requires: Node 22, `npm ci` done in apps/web, Playwright + Chromium available.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
export STUB_PORT="${STUB_PORT:-54399}" APP_PORT="${APP_PORT:-3123}"
export APP_URL="http://localhost:${APP_PORT}"

node "$root/testing/e2e/stub-supabase.mjs" & stub=$!
trap 'kill $stub ${app:-} 2>/dev/null || true' EXIT

cd "$root/apps/web"
# NEXT_PUBLIC_* are inlined at build time, so the stub URL must be set for the build.
NEXT_TELEMETRY_DISABLED=1 NEXT_PUBLIC_SUPABASE_URL="http://127.0.0.1:${STUB_PORT}" NEXT_PUBLIC_SUPABASE_ANON_KEY=stub \
  npx next build >/dev/null
PORT="$APP_PORT" npx next start >/dev/null 2>&1 & app=$!
for _ in $(seq 1 60); do curl -fs -o /dev/null "$APP_URL/signup" && break; sleep 0.5; done

node "$root/testing/e2e/onboarding.e2e.mjs"
