import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { isEmail, isIsoDate, parseAmount, validateSignup } from './validation.ts';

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

// Same vectors as Android :core and iOS ProMoneyCore (shared/validation-specs).
const vectors = JSON.parse(readFileSync(new URL('../../../../shared/validation-specs/signup-vectors.json', import.meta.url), 'utf8')) as {
  cases: { name: string; email: string; password: string; expect: string; normalizedName?: string; normalizedEmail?: string }[];
};

test('signup validation matches shared vectors (name + email + password only)', () => {
  for (const c of vectors.cases) {
    const r = validateSignup(c);
    if (c.expect === 'ok') {
      assert.equal(r.ok, true, JSON.stringify(c));
      if (r.ok) {
        assert.equal(r.value.name, c.normalizedName);
        assert.equal(r.value.email, c.normalizedEmail);
      }
    } else {
      assert.deepEqual(r, { ok: false, error: c.expect }, JSON.stringify(c));
    }
  }
});

test('email check', () => {
  assert.equal(isEmail('a@b.co'), true);
  assert.equal(isEmail('a@b'), false);
});
