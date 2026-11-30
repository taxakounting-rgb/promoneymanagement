import { test } from 'node:test';
import assert from 'node:assert/strict';
import { formatMoney } from './format.ts';

const PKR = { code: 'PKR', minorUnits: 2, displayDecimals: 0 };
const USD = { code: 'USD', minorUnits: 2, displayDecimals: 2 };
const KWD = { code: 'KWD', minorUnits: 3, displayDecimals: 3 };

test('PKR shows whole rupees unless paisa are present', () => {
  assert.equal(formatMoney('1250.0000', PKR), 'Rs 1,250');
  assert.equal(formatMoney('1250.5000', PKR), 'Rs 1,250.50');
  assert.equal(formatMoney('1250.0000', PKR, { alwaysMinor: true }), 'Rs 1,250.00');
});

test('large values keep every digit (no float rounding)', () => {
  assert.equal(formatMoney('123456789012345.6700', USD), '$ 123,456,789,012,345.67');
});

test('signs', () => {
  assert.equal(formatMoney('-276854.3300', PKR), '−Rs 276,854.33');
  assert.equal(formatMoney('5000', PKR, { signed: true }), '+Rs 5,000');
  assert.equal(formatMoney('0', PKR, { signed: true }), 'Rs 0');
  assert.equal(formatMoney('-0.0000', USD), '$ 0.00');
});

test('three-decimal currencies', () => {
  assert.equal(formatMoney('2.5', KWD), 'KWD 2.500');
});
