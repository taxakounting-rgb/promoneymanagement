import { test } from 'node:test';
import assert from 'node:assert/strict';
import { can, endOfDayPk, errorText, groupAmount, isAmount, csvCell, toCsv } from './format.ts';

test('groups amounts without floating point', () => {
  assert.equal(groupAmount('999.50'), '999.50');
  assert.equal(groupAmount('1234567.5'), '1,234,567.50');
  assert.equal(groupAmount('-25000.0000'), '-25,000.0000');
  assert.equal(groupAmount('0'), '0');
  assert.equal(groupAmount(null), '-');
});

test('accepts only plain amounts with up to 2 decimals', () => {
  assert.ok(isAmount('999.50'));
  assert.ok(isAmount('0'));
  assert.ok(!isAmount('1e5'));
  assert.ok(!isAmount('12.345'));
  assert.ok(!isAmount('-5'));
  assert.ok(!isAmount('abc'));
});

test('end of day in Pakistan', () => {
  assert.equal(endOfDayPk('2026-12-31'), '2026-12-31T23:59:59+05:00');
  assert.equal(endOfDayPk('31/12/2026'), null);
});

test('roles', () => {
  assert.ok(can('owner', 'admin'));
  assert.ok(can('admin', 'support'));
  assert.ok(!can('support', 'admin'));
  assert.ok(!can(null, 'support'));
});

test('error messages', () => {
  assert.equal(errorText('not_admin'), 'Your account does not have permission for this.');
  assert.match(errorText('new row violates check constraint "plan_payments_reference_check"'), /card number/);
});

test('csv cells are quoted and never start a formula', () => {
  assert.equal(csvCell('plain'), 'plain');
  assert.equal(csvCell('a,b'), '"a,b"');
  assert.equal(csvCell('say "hi"'), '"say ""hi"""');
  assert.equal(csvCell('=HYPERLINK("x")'), `"'=HYPERLINK(""x"")"`);
  assert.equal(csvCell('+92300'), "'+92300");
  assert.equal(csvCell('-500.25'), '-500.25');
  assert.equal(csvCell(null), '');
  assert.equal(toCsv(['a', 'b'], [[1, 'x']]), 'a,b\r\n1,x\r\n');
});
