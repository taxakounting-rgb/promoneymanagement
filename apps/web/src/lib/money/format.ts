// Money display rules (calculation-spec §2.1, web design system §2.1).
// Values arrive as decimal STRINGS from the API (selected as ::text) and are
// never converted to JS numbers.
import { dec, toFixed } from './decimal.ts';

export type CurrencyMeta = { code: string; minorUnits: number; displayDecimals: number };

const SYMBOLS: Record<string, string> = {
  PKR: 'Rs', USD: '$', EUR: '€', GBP: '£', INR: '₹', JPY: '¥', AED: 'AED', SAR: 'SAR', CAD: 'CA$', AUD: 'A$',
};

const group = (digits: string): string => digits.replace(/\B(?=(\d{3})+(?!\d))/g, ',');

/**
 * Formats an exact decimal string. Uses the currency's display decimals, but
 * always shows the exact value when the fractional part is non-zero
 * (Rs 1,250 vs Rs 1,250.50). `signed` adds '+' to positive values.
 */
export function formatMoney(value: string, meta: CurrencyMeta, opts: { signed?: boolean; alwaysMinor?: boolean } = {}): string {
  const d = dec(value);
  const exact = toFixed(d, Math.max(d.s, meta.minorUnits));
  const negative = exact.startsWith('-');
  const unsigned = negative ? exact.slice(1) : exact;
  const [intPart = '0', fracRaw = ''] = unsigned.split('.');
  const frac = fracRaw.slice(0, meta.minorUnits).padEnd(meta.minorUnits, '0');
  const fracIsZero = /^0*$/.test(frac);
  const places = opts.alwaysMinor || !fracIsZero ? meta.minorUnits : meta.displayDecimals;
  const shownFrac = places > 0 ? `.${frac.slice(0, places).padEnd(places, '0')}` : '';
  const isZero = /^0*$/.test(intPart) && fracIsZero;
  const sign = negative && !isZero ? '−' : opts.signed && !isZero ? '+' : '';
  const symbol = SYMBOLS[meta.code] ?? meta.code;
  return `${sign}${symbol} ${group(intPart.replace(/^0+(?=\d)/, ''))}${shownFrac}`;
}

export function isNegative(value: string): boolean {
  return dec(value).c < 0n;
}

export function isZeroAmount(value: string): boolean {
  return dec(value).c === 0n;
}

export const fallbackMeta = (code: string): CurrencyMeta => ({ code, minorUnits: 2, displayDecimals: 2 });
