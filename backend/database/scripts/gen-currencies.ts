// Generates the INSERT statement for public.currencies used in migration
// 20261201000200_reference_data.sql.
//
//   node backend/database/scripts/gen-currencies.ts > /tmp/currencies.sql
//
// minor_units  = ISO 4217 minor units (storage + calculation precision).
// display_decimals = CLDR display precision (what users normally see).
// The two differ for e.g. PKR (ISO 2, CLDR 0). See shared/financial-specs/calculation-spec.md §2.

const ISO_ZERO = new Set([
  'BIF', 'CLP', 'DJF', 'GNF', 'ISK', 'JPY', 'KMF', 'KRW', 'PYG', 'RWF',
  'UGX', 'UYI', 'VND', 'VUV', 'XAF', 'XOF', 'XPF',
]);
const ISO_THREE = new Set(['BHD', 'IQD', 'JOD', 'KWD', 'LYD', 'OMR', 'TND']);
const ISO_FOUR = new Set(['CLF', 'UYW']);
// Codes that are not spendable currencies (precious metals, testing, SDR, funds).
const EXCLUDE = new Set(['XAG', 'XAU', 'XBA', 'XBB', 'XBC', 'XBD', 'XDR', 'XPD', 'XPT', 'XSU', 'XTS', 'XUA', 'XXX', 'CHE', 'CHW', 'COU', 'MXV', 'USN', 'BOV']);
const PRIORITY = ['PKR', 'USD', 'AED', 'GBP', 'EUR', 'SAR', 'CAD', 'AUD', 'INR'];

const names = new Intl.DisplayNames(['en'], { type: 'currency' });
const rows: string[] = [];
for (const code of Intl.supportedValuesOf('currency')) {
  if (EXCLUDE.has(code)) continue;
  const minor = ISO_ZERO.has(code) ? 0 : ISO_THREE.has(code) ? 3 : ISO_FOUR.has(code) ? 4 : 2;
  const fmt = new Intl.NumberFormat('en', { style: 'currency', currency: code });
  const display = Math.min(fmt.resolvedOptions().maximumFractionDigits ?? minor, minor);
  const symbol = fmt.formatToParts(0).find((p) => p.type === 'currency')?.value ?? code;
  const name = (names.of(code) ?? code).replace(/'/g, "''");
  const prio = PRIORITY.indexOf(code);
  const sort = prio >= 0 ? prio + 1 : 1000;
  rows.push(`  ('${code}', '${name}', '${symbol.replace(/'/g, "''")}', ${minor}, ${display}, ${sort})`);
}
console.log('insert into public.currencies (code, name, symbol, minor_units, display_decimals, sort_order) values');
console.log(rows.join(',\n') + '\non conflict (code) do nothing;');
