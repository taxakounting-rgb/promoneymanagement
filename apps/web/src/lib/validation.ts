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

export const PASSWORD_MIN = 8;
export const NAME_MAX = 100;

export type SignupInput = { name: string; email: string; password: string };
export type SignupError = 'invalid_name' | 'invalid_email' | 'weak_password';

/**
 * v3 direct signup: full name + email + password (8+). Nothing else —
 * no phone, no currency, no captcha. Mirrors the Android/iOS validators.
 */
export function validateSignup(raw: { name?: unknown; email?: unknown; password?: unknown }):
  { ok: true; value: SignupInput } | { ok: false; error: SignupError } {
  const name = typeof raw.name === 'string' ? raw.name.trim().replace(/\s+/g, ' ') : '';
  const email = typeof raw.email === 'string' ? raw.email.trim().toLowerCase() : '';
  const password = typeof raw.password === 'string' ? raw.password : '';
  if (name.length < 1 || name.length > NAME_MAX) return { ok: false, error: 'invalid_name' };
  if (!isEmail(email)) return { ok: false, error: 'invalid_email' };
  if ([...password].length < PASSWORD_MIN) return { ok: false, error: 'weak_password' };
  return { ok: true, value: { name, email, password } };
}

/** Pragmatic address check (the auth server is the final authority). */
export function isEmail(s: string): boolean {
  return s.length <= 254 && /^[^\s@]+@[^\s@.]+(\.[^\s@.]+)+$/.test(s);
}

export const ONBOARDING_ACCOUNT_TYPES = ['cash', 'bank_current', 'bank_savings', 'digital_wallet'] as const;
export type OnboardingAccountType = (typeof ONBOARDING_ACCOUNT_TYPES)[number];
