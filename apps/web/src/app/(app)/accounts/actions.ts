'use server';
import { revalidatePath } from 'next/cache';
import { createClient } from '@/lib/supabase/server';
import { getCurrencies } from '@/lib/data';
import { errorKey, type FormState } from '@/lib/errors';
import { isIsoDate, isUuid, parseAmount, parseAmountOrZero } from '@/lib/validation';

const TYPES = ['cash', 'bank_current', 'bank_savings', 'digital_wallet', 'credit_card', 'investment', 'loan', 'other_asset', 'other_liability'] as const;
const LIABILITIES = new Set(['credit_card', 'loan', 'other_liability']);
const s = (fd: FormData, k: string) => (typeof fd.get(k) === 'string' ? (fd.get(k) as string).trim() : '');

export async function addAccount(_: FormState, fd: FormData): Promise<FormState> {
  const name = s(fd, 'name').slice(0, 80);
  const type = s(fd, 'type') as (typeof TYPES)[number];
  const currency = s(fd, 'currency');
  const openingDate = s(fd, 'opening_date');
  if (!name || !TYPES.includes(type)) return { ok: false, error: 'required' };
  if (!isIsoDate(openingDate)) return { ok: false, error: 'invalid_date' };
  const meta = (await getCurrencies()).get(currency);
  if (!meta) return { ok: false, error: 'required' };

  const opening = parseAmountOrZero(s(fd, 'opening_balance'), meta.minorUnits);
  if (!opening.ok) return { ok: false, error: opening.error };
  // Liabilities are stored negative while money is owed (calculation-spec §3.2).
  const openingSigned = LIABILITIES.has(type) && opening.value !== '0' ? `-${opening.value}` : opening.value;

  let cardLimit: string | null = null;
  let statementDay = 1;
  if (type === 'credit_card') {
    const lim = parseAmount(s(fd, 'credit_limit'), meta.minorUnits);
    if (!lim.ok) return { ok: false, error: lim.error };
    cardLimit = lim.value;
    statementDay = Number(s(fd, 'statement_day'));
    if (!Number.isInteger(statementDay) || statementDay < 1 || statementDay > 31) return { ok: false, error: 'required' };
  }
  const last4 = s(fd, 'last4');
  if (last4 && !/^\d{4}$/.test(last4)) return { ok: false, error: 'required' };

  const supabase = await createClient();
  const id = crypto.randomUUID();
  const { error } = await supabase.from('accounts').insert({
    id, name, type, currency_code: currency, opening_balance: openingSigned, opening_date: openingDate,
    account_last4: type === 'credit_card' ? null : last4 || null,
  });
  if (error) return { ok: false, error: errorKey(error) };

  if (type === 'credit_card' && cardLimit) {
    const { error: cardErr } = await supabase.from('credit_cards').insert({
      account_id: id, bank_name: name, credit_limit: cardLimit, statement_day: statementDay, last4: last4 || null,
    });
    if (cardErr) return { ok: false, error: errorKey(cardErr) };
  }
  revalidatePath('/', 'layout');
  return { ok: true, message: 'saved' };
}

export async function archiveAccount(fd: FormData): Promise<void> {
  const id = s(fd, 'id');
  if (!isUuid(id)) return;
  const supabase = await createClient();
  const { data } = await supabase.from('accounts').select('version').eq('id', id).maybeSingle();
  if (!data) return;
  await supabase.from('accounts').update({ archived_at: new Date().toISOString(), version: data.version }).eq('id', id);
  revalidatePath('/', 'layout');
}
