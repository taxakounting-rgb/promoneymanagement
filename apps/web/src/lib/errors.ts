import type { Dictionary } from './i18n/dictionaries';

export type ErrorKey = keyof Dictionary['errors'];

/**
 * Maps database / auth errors to a dictionary key. The database raises
 * custom SQLSTATEs (PM4xx) whose `message` is a stable machine code.
 * Raw database text is never shown to users.
 */
export function errorKey(err: { code?: string; message?: string; status?: number } | null | undefined): ErrorKey {
  if (!err) return 'generic';
  const msg = err.message ?? '';
  const known: ErrorKey[] = [
    'version_conflict', 'account_not_found', 'account_archived', 'category_kind_mismatch', 'amount_precision_exceeded',
    'fx_to_amount_required', 'same_currency_amount_mismatch', 'card_payment_target_not_card', 'use_compound_operation_api',
    'unsupported_currency', 'invalid_account_name', 'onboarding_account_type_not_allowed',
  ];
  const hit = known.find((k) => msg === k || msg.includes(k));
  if (hit) return hit;
  if (err.code === 'invalid_credentials' || /invalid login credentials/i.test(msg)) return 'invalid_credentials';
  if (err.code === 'email_not_confirmed' || /email not confirmed/i.test(msg)) return 'email_not_confirmed';
  if (err.code === 'weak_password' || /password should be/i.test(msg)) return 'weak_password';
  if (err.code === 'email_address_invalid' || /invalid format|email address .* is invalid/i.test(msg)) return 'invalid_email';
  if (err.code === 'user_already_exists' || /already registered/i.test(msg)) return 'user_exists';
  if (err.status === 429 || err.code === 'over_request_rate_limit') return 'rate_limited';
  return 'generic';
}

export type FormState = { ok: boolean; error?: ErrorKey; message?: 'saved' | 'deleted' | 'checkEmail' | 'resetSent' | 'passwordUpdated' | 'verifySent' } | null;
