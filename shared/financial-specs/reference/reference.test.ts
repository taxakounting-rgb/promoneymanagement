// node --test shared/financial-specs/reference/reference.test.ts
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { add, dec, divRoundHalfEven, roundHalfEven, toFixed } from './decimal.ts';
import { addMonthsClamped, daysBetween } from './dates.ts';
import { amortizationSchedule, type Method } from './amortization.ts';
import { allocatePayment, simpleInterestAccrued } from './debts.ts';
import { healthScore, type HealthInputs } from './health-score.ts';

const vectors = (name: string) =>
  JSON.parse(readFileSync(new URL(`../vectors/${name}.json`, import.meta.url), 'utf8')).cases;
const f = (d: { c: bigint; s: number }, p?: number) => toFixed(d, p);

test('decimal: exact add (no 0.1 + 0.2 problem)', () => {
  assert.equal(f(add(dec('0.1'), dec('0.2'))), '0.3');
});

test('decimal: banker\'s rounding matches SQL', () => {
  const cases: [string, number, string][] = [
    ['2.5', 0, '2'], ['3.5', 0, '4'], ['-2.5', 0, '-2'], ['0.125', 2, '0.12'], ['0.135', 2, '0.14'], ['1.0049', 2, '1.00'],
  ];
  for (const [v, p, want] of cases) assert.equal(f(roundHalfEven(dec(v), p)), want, `${v}@${p}`);
  assert.equal(f(divRoundHalfEven(dec('2'), dec('3'), 2)), '0.67');
  assert.equal(f(divRoundHalfEven(dec('-1'), dec('3'), 3)), '-0.333');
});

test('dates: month-end clamping without drift', () => {
  assert.equal(addMonthsClamped('2026-01-31', 1), '2026-02-28');
  assert.equal(addMonthsClamped('2028-01-31', 1), '2028-02-29');
  assert.equal(addMonthsClamped('2026-01-31', 2), '2026-03-31');
  assert.equal(addMonthsClamped('2026-11-15', 3), '2027-02-15');
  assert.equal(daysBetween('2026-01-01', '2026-04-11'), 100);
  assert.throws(() => addMonthsClamped('2026-02-29', 1), /invalid date/);   // 2026 is not a leap year
});

test('amortization: hand-derived vectors', () => {
  for (const v of vectors('amortization')) {
    if (!v.expected) continue;
    const rows = amortizationSchedule(v.principal, v.rate, v.months, v.firstDue, v.places, v.method as Method);
    const e = v.expected;
    const sum = (k: 'principal' | 'interest') => f(rows.reduce((a, r) => add(a, r[k]), dec('0')), v.places);
    if (e.installment) assert.equal(f(rows[0].installment, v.places), e.installment, `${v.id} installment`);
    if (e.firstInterest) assert.equal(f(rows[0].interest, v.places), e.firstInterest, `${v.id} first interest`);
    if (e.firstPrincipal) assert.equal(f(rows[0].principal, v.places), e.firstPrincipal, `${v.id} first principal`);
    if (e.lastPrincipal) assert.equal(f(rows.at(-1)!.principal, v.places), e.lastPrincipal, `${v.id} last principal`);
    if (e.sumPrincipal) assert.equal(sum('principal'), e.sumPrincipal, `${v.id} sum principal`);
    if (e.sumInterest) assert.equal(sum('interest'), e.sumInterest, `${v.id} sum interest`);
    if (e.lastDue) assert.equal(rows.at(-1)!.dueDate, e.lastDue, `${v.id} last due`);
    if (e.dueDates) assert.deepEqual(rows.map((r) => r.dueDate), e.dueDates, `${v.id} due dates`);
  }
});

test('amortization: every schedule closes at exactly zero', () => {
  for (const v of vectors('amortization')) {
    const rows = amortizationSchedule(v.principal, v.rate, v.months, v.firstDue, v.places, v.method as Method);
    assert.equal(rows.at(-1)!.closingBalance.c, 0n, v.id);
    assert.equal(f(rows.reduce((a, r) => add(a, r.principal), dec('0')), v.places), f(dec(v.principal), v.places), v.id);
  }
});

test('debts: simple interest matches the SQL test (040_debts)', () => {
  assert.equal(f(simpleInterestAccrued('100000', '12', '2026-01-01', '2026-04-11', [], 2)), '3287.67');
  assert.equal(f(simpleInterestAccrued('100000', '12', '2026-01-01', '2026-07-20',
    [{ date: '2026-04-11', principalPortion: '6712.33' }], 2)), '6354.66');
});

test('debts: allocation order', () => {
  const out = { principal: '100000', interest: '3287.67', charges: '500' };
  const a = allocatePayment('10000', out, 'interest_first');
  assert.deepEqual([f(a.charges), f(a.interest), f(a.principal)], ['500', '3287.67', '6212.33']);
  const b = allocatePayment('10000', out, 'principal_first');
  assert.deepEqual([f(b.principal), f(b.interest), f(b.charges)], ['10000', '0', '0']);
  assert.throws(() => allocatePayment('1000000', out, 'interest_first'), /payment_exceeds_outstanding/);
});

test('health score: hand-derived vectors', () => {
  for (const v of vectors('health-score')) {
    const got = healthScore(v.inputs as HealthInputs);
    assert.equal(got.score, v.expected.score, `${v.id} score`);
    assert.equal(got.grade, v.expected.grade, `${v.id} grade`);
    assert.equal(got.availablePoints, v.expected.availablePoints, `${v.id} available`);
    for (const [k, pts] of Object.entries(v.expected.points ?? {})) {
      assert.equal(got.components.find((c) => c.key === k)!.points, pts, `${v.id} ${k}`);
    }
  }
});
