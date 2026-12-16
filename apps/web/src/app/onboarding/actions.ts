'use server';
import { createClient } from '@/lib/supabase/server';
import { getCurrencies } from '@/lib/data';
import { errorKey, type ErrorKey } from '@/lib/errors';
import { ONBOARDING_ACCOUNT_TYPES, parseAmount, parseAmountOrZero, type OnboardingAccountType } from '@/lib/validation';

export type OnboardingState =
  | { ok: true; summary: { currency: string; accountName: string; accountType: OnboardingAccountType; balance: string; budget: string | null } }
  | { ok: false; error: ErrorKey; field?: 'currency' | 'account' | 'balance' | 'budget' }
  | null;

const s = (fd: FormData, k: string) => (typeof fd.get(k) === 'string' ? (fd.get(k) as string).trim() : '');

/**
 * Commits wizard steps 1–3 atomically via public.complete_onboarding (RLS applies;
 * idempotent on retry). Amounts travel as exact decimal strings — never floats.
 */
export async function completeOnboarding(_: OnboardingState, fd: FormData): Promise<OnboardingState> {
  const currencies = await getCurrencies();
  const currency = s(fd, 'currency').toUpperCase();
  const meta = currencies.get(currency);
  if (!meta) return { ok: false, error: 'unsupported_currency', field: 'currency' };

  const accountType = s(fd, 'account_type') as OnboardingAccountType;
  if (!ONBOARDING_ACCOUNT_TYPES.includes(accountType)) return { ok: false, error: 'onboarding_account_type_not_allowed', field: 'account' };
  const accountName = s(fd, 'account_name').replace(/\s+/g, ' ');
  if (accountName.length < 1 || accountName.length > 80) return { ok: false, error: 'invalid_account_name', field: 'account' };

  const balance = parseAmountOrZero(s(fd, 'balance'), meta.minorUnits);
  if (!balance.ok) return { ok: false, error: balance.error, field: 'balance' };

  let budget: string | null = null;
  if (s(fd, 'skip_budget') !== '1' && s(fd, 'budget') !== '') {
    const b = parseAmount(s(fd, 'budget'), meta.minorUnits);
    if (!b.ok) return { ok: false, error: b.error, field: 'budget' };
    budget = b.value;
  }

  const supabase = await createClient();
  const { error } = await supabase.rpc('complete_onboarding', {
    p_default_currency: currency,
    p_account_name: accountName,
    p_account_type: accountType,
    p_opening_balance: balance.value,   // string → NUMERIC on the server, no float hop
    p_monthly_budget: budget,
  });
  if (error) return { ok: false, error: errorKey(error) };
  // No revalidatePath here: re-rendering this page would redirect (onboarding is now
  // complete) before step 4 is shown. /dashboard is dynamic and renders fresh on navigation.
  return { ok: true, summary: { currency, accountName, accountType, balance: balance.value, budget } };
}
