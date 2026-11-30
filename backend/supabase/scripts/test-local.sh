#!/usr/bin/env bash
# Applies the shim + all migrations to a fresh database on a plain PostgreSQL
# server and runs every pgTAP test file. Used by CI (backend.yml) and locally.
#   PGHOST/PGPORT/PGUSER must point at a superuser connection.
#   Usage: backend/supabase/scripts/test-local.sh [--migrate-only]
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
db="${PM_TEST_DB:-promoney_test}"
psql_q() { psql -X -v ON_ERROR_STOP=1 -q "$@"; }

psql_q -d postgres -c "drop database if exists ${db}" -c "create database ${db}"
psql_q -d "$db" -f "$here/../database/ci-shim/00_supabase_shim.sql"
for f in "$here"/migrations/*.sql; do
  echo "== migrate $(basename "$f")"
  psql_q -d "$db" -f "$f"
done
psql_q -d "$db" -c "create extension if not exists pgtap with schema extensions"
[[ "${1:-}" == "--migrate-only" ]] && exit 0

fail=0
for t in "$here"/tests/*.test.sql; do
  out="$(psql -X -q -t -A -d "$db" -v ON_ERROR_STOP=1 -f "$here/tests/_helpers.sql" -f "$t" 2>&1 | grep -v NOTICE)" \
    || { echo "FAIL $(basename "$t")"; echo "$out" | tail -20; fail=1; continue; }
  planned="$(grep -oE '^1\.\.[0-9]+' <<<"$out" | head -1 | cut -d. -f3)"
  passed="$(grep -cE '^ok [0-9]+' <<<"$out" || true)"
  if grep -qE '^not ok|^# Looks like|ERROR' <<<"$out" || [[ "$planned" != "$passed" ]]; then
    echo "FAIL $(basename "$t") (planned ${planned:-?}, passed $passed)"; grep -E '^not ok|^#|ERROR' <<<"$out" | head -40; fail=1
  else
    echo "PASS $(basename "$t") ($passed/$planned)"
  fi
done
exit $fail
