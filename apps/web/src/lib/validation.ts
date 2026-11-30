// Client + server validation that mirrors the database rules. The database
// remains the final authority (it rejects anything these checks miss).

/** Positive amount with at most `minorUnits` decimals, ≤ 15 integer digits. Accepts "1,250.50". */
export function parseAmount(raw: string, minorUnits: number): { ok: true; value: string } | { ok: false; error: 'required' | 'invalid_amount' | 'amount_precision_exceeded' } {
  const s = raw.trim().replace(/,/g, '');
  if (s === '') return { ok: false, error: 'required' };
  if (!/^\d{1,15}(\.\d+)?$/.test(s)) return { ok: false, error: 'invalid_amount' };
  const frac = s.split('.')[1] ?? '';
  if (frac.length > minorUnits) return { ok: false, error: 'amount_precision_exceeded' };
  if (/^0*(\.0*)?$/.test(s)) return { ok: false, error: 'invalid_amount' };
  return { ok: true, value: s };
}

/** Like parseAmount but allows zero (opening balances). */
export function parseAmountOrZero(raw: string, minorUnits: number) {
  const s = raw.trim().replace(/,/g, '');
  if (s === '' || /^0*(\.0*)?$/.test(s)) return { ok: true as const, value: '0' };
  return parseAmount(raw, minorUnits);
}

export function isIsoDate(s: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(s)) return false;
  const [y, m, d] = s.split('-').map(Number) as [number, number, number];
  const dt = new Date(Date.UTC(y, m - 1, d));
  return dt.getUTCFullYear() === y && dt.getUTCMonth() === m - 1 && dt.getUTCDate() === d;
}

export function isUuid(s: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(s);
}
