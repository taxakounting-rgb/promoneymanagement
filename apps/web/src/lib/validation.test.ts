import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isIsoDate, parseAmount } from './validation.ts';

test('amount parsing mirrors DB precision rules', () => {
  assert.deepEqual(parseAmount('1,250.50', 2), { ok: true, value: '1250.50' });
  assert.deepEqual(parseAmount('1.234', 2), { ok: false, error: 'amount_precision_exceeded' });
  assert.deepEqual(parseAmount('12.5', 0), { ok: false, error: 'amount_precision_exceeded' });
  assert.deepEqual(parseAmount('0', 2), { ok: false, error: 'invalid_amount' });
  assert.deepEqual(parseAmount('-5', 2), { ok: false, error: 'invalid_amount' });
  assert.deepEqual(parseAmount('1e5', 2), { ok: false, error: 'invalid_amount' });
  assert.deepEqual(parseAmount(' ', 2), { ok: false, error: 'required' });
});

test('dates', () => {
  assert.equal(isIsoDate('2028-02-29'), true);
  assert.equal(isIsoDate('2026-02-29'), false);
  assert.equal(isIsoDate('30/11/2026'), false);
});
