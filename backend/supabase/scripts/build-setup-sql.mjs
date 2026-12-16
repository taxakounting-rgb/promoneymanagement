#!/usr/bin/env node
// Regenerates setup/supabase-setup.sql (one-paste setup for a new Supabase project)
// from migrations/, skipping the cron migration (its jobs call Edge Functions), and
// setup/supabase-upgrade.sql (the safe-to-rerun later migrations, for projects that
// were set up with an older version of the app).
//   node backend/supabase/scripts/build-setup-sql.mjs          -> writes the file
//   node backend/supabase/scripts/build-setup-sql.mjs --check  -> exits 1 if it is stale
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';

const root = new URL('../', import.meta.url);
const UPGRADE_FROM = '20261201001600';
const SKIP = new Set(['20261201001400_scheduled_jobs.sql']);
const header = `-- ============================================================================
-- ProMoney Management — ONE-TIME SETUP for a new Supabase project
-- Paste this whole file into Supabase Dashboard -> SQL Editor -> New query -> Run.
-- It is all migrations in backend/supabase/migrations EXCEPT 1400_scheduled_jobs
-- (cron jobs call Edge Functions that are not built yet).
-- Generated from the migrations folder. Do not edit by hand.
-- Run it only once per project. For later changes use the Supabase CLI (supabase db push).
-- ============================================================================
`;
const files = readdirSync(new URL('migrations/', root)).filter((f) => f.endsWith('.sql') && !SKIP.has(f)).sort();
let out = header;
for (const f of files) {
  out += `${out === header ? '\n\n' : '\n'}-- >>> ${f}\n` + readFileSync(new URL(`migrations/${f}`, root), 'utf8');
}
const upgradeHeader = `-- ============================================================================
-- ProMoney Management — UPGRADE an existing Supabase project to the latest schema
-- Paste this whole file into Supabase Dashboard -> SQL Editor -> New query -> Run.
-- It contains only the migrations from ${UPGRADE_FROM} onward, and every one of them is
-- safe to run again, so running it on an already up-to-date project changes nothing.
-- Generated from the migrations folder. Do not edit by hand.
-- ============================================================================
`;
let up = upgradeHeader;
for (const f of files.filter((f) => f >= UPGRADE_FROM)) {
  up += `${up === upgradeHeader ? '\n\n' : '\n'}-- >>> ${f}\n` + readFileSync(new URL(`migrations/${f}`, root), 'utf8');
}
const outputs = [['setup/supabase-setup.sql', out], ['setup/supabase-upgrade.sql', up]];
if (process.argv.includes('--check')) {
  for (const [path, text] of outputs) {
    let cur = '';
    try { cur = readFileSync(new URL(path, root), 'utf8'); } catch { /* missing counts as stale */ }
    if (cur !== text) { console.error(`${path} is stale: run node backend/supabase/scripts/build-setup-sql.mjs`); process.exit(1); }
  }
  console.log(`setup + upgrade SQL up to date (${files.length} migrations)`);
} else {
  for (const [path, text] of outputs) writeFileSync(new URL(path, root), text);
  console.log(`wrote setup/supabase-setup.sql (${files.length} migrations) and setup/supabase-upgrade.sql`);
}
