#!/usr/bin/env node
// Cross-engine parity: runs every amortisation vector through the TypeScript
// reference engine AND private.amortization_schedule in PostgreSQL and
// requires identical rows (seq, due date, interest, principal, installment).
//
//   PGHOST=... PGPORT=... PGUSER=... PM_TEST_DB=promoney_test \
//     node testing/cross-engine/amortization-parity.mjs
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { amortizationSchedule } from '../../shared/financial-specs/reference/amortization.ts';
import { toFixed } from '../../shared/financial-specs/reference/decimal.ts';

const db = process.env.PM_TEST_DB ?? 'promoney_test';
const { cases } = JSON.parse(readFileSync(new URL('../../shared/financial-specs/vectors/amortization.json', import.meta.url), 'utf8'));

let failures = 0; let rowsCompared = 0;
for (const v of cases) {
  const ts = amortizationSchedule(v.principal, v.rate, v.months, v.firstDue, v.places, v.method)
    .map((r) => [r.seqNo, r.dueDate, toFixed(r.interest, v.places), toFixed(r.principal, v.places), toFixed(r.installment, v.places)].join('|'));
  const fx = (col) => `round(${col}, ${v.places})::text`;
  const sql = `select seq_no || '|' || due_date || '|' || ${fx('interest')} || '|' || ${fx('principal')} || '|' || ${fx('installment')}
                 from private.amortization_schedule(${v.principal}, ${v.rate}, ${v.months}, '${v.firstDue}', ${v.places}, '${v.method}')
                order by seq_no`;
  const out = execFileSync('psql', ['-X', '-q', '-t', '-A', '-v', 'ON_ERROR_STOP=1', '-d', db, '-c', sql], { encoding: 'utf8' })
    .trim().split('\n').filter(Boolean);
  rowsCompared += ts.length;
  const mismatch = ts.findIndex((row, i) => row !== out[i]);
  if (ts.length !== out.length || mismatch !== -1) {
    failures++;
    console.log(`FAIL ${v.id}: ts rows=${ts.length} sql rows=${out.length}`);
    if (mismatch !== -1) console.log(`  first diff at row ${mismatch + 1}\n  ts : ${ts[mismatch]}\n  sql: ${out[mismatch]}`);
  } else {
    console.log(`PASS ${v.id} (${ts.length} rows, installment ${ts[0].split('|')[4]})`);
  }
}
console.log(`${cases.length - failures}/${cases.length} vectors identical across engines; ${rowsCompared} rows compared`);
process.exit(failures ? 1 : 0);
