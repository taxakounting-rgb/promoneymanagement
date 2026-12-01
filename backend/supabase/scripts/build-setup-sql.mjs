#!/usr/bin/env node
// Regenerates setup/supabase-setup.sql (one-paste setup for a new Supabase project)
// from migrations/, skipping the cron migration (its jobs call Edge Functions).
//   node backend/supabase/scripts/build-setup-sql.mjs          -> writes the file
//   node backend/supabase/scripts/build-setup-sql.mjs --check  -> exits 1 if it is stale
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';

const root = new URL('../', import.meta.url);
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
const target = new URL('setup/supabase-setup.sql', root);
if (process.argv.includes('--check')) {
  const cur = readFileSync(target, 'utf8');
  if (cur !== out) { console.error('setup/supabase-setup.sql is stale: run node backend/supabase/scripts/build-setup-sql.mjs'); process.exit(1); }
  console.log(`setup SQL up to date (${files.length} migrations)`);
} else {
  writeFileSync(target, out);
  console.log(`wrote setup/supabase-setup.sql (${files.length} migrations)`);
}
