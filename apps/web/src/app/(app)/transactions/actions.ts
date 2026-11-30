'use server';
import { revalidatePath } from 'next/cache';
import { createClient } from '@/lib/supabase/server';
import { getCurrencies } from '@/lib/data';
import { errorKey, type FormState } from '@/lib/errors';
import { isIsoDate, isUuid, parseAmount } from '@/lib/validation';

const s = (fd: FormData, k: string) => (typeof fd.get(k) === 'string' ? (fd.get(k) as string).trim() : '');

/** Income or expense in the account's currency. The client UUID makes retries safe. */
export async function addTransaction(_: FormState, fd: FormData): Promise<FormState> {
  const kind = s(fd, 'kind');
  const accountId = s(fd, 'account_id');
  const categoryId = s(fd, 'category_id');
  const date = s(fd, 'txn_date');
  const clientId = s(fd, 'client_id');
  if (kind !== 'income' && kind !== 'expense') return { ok: false, error: 'generic' };
  if (!isUuid(accountId)) return { ok: false, error: 'required' };
  if (!isIsoDate(date)) return { ok: false, error: 'invalid_date' };

  const supabase = await createClient();
  const { data: account } = await supabase.from('accounts').select('currency_code').eq('id', accountId).maybeSingle();
  if (!account) return { ok: false, error: 'account_not_found' };
  const meta = (await getCurrencies()).get(account.currency_code as string);
  const amount = parseAmount(s(fd, 'amount'), meta?.minorUnits ?? 2);
  if (!amount.ok) return { ok: false, error: amount.error };

  const { error } = await supabase.from('transactions').upsert(
    {
      id: isUuid(clientId) ? clientId : crypto.randomUUID(),
      account_id: accountId,
      kind,
      amount: amount.value,
      currency_code: account.currency_code,
      txn_date: date,
      category_id: isUuid(categoryId) ? categoryId : null,
      description: s(fd, 'description').slice(0, 200) || null,
      source: 'manual',
    },
    { onConflict: 'id', ignoreDuplicates: true },
  );
  if (error) return { ok: false, error: errorKey(error) };
  revalidatePath('/', 'layout');
  return { ok: true, message: 'saved' };
}

/** Transfer between own accounts; paying a credit card is a transfer, never an expense. */
export async function addTransfer(_: FormState, fd: FormData): Promise<FormState> {
  const fromId = s(fd, 'from_account_id');
  const toId = s(fd, 'to_account_id');
  const date = s(fd, 'txn_date');
  const clientId = s(fd, 'client_id');
  if (!isUuid(fromId) || !isUuid(toId)) return { ok: false, error: 'required' };
  if (fromId === toId) return { ok: false, error: 'same_accounts' };
  if (!isIsoDate(date)) return { ok: false, error: 'invalid_date' };

  const supabase = await createClient();
  const { data: accts } = await supabase.from('accounts').select('id, type, currency_code').in('id', [fromId, toId]);
  const from = accts?.find((a) => a.id === fromId);
  const to = accts?.find((a) => a.id === toId);
  if (!from || !to) return { ok: false, error: 'account_not_found' };
  const currencies = await getCurrencies();
  const amount = parseAmount(s(fd, 'amount'), currencies.get(from.currency_code as string)?.minorUnits ?? 2);
  if (!amount.ok) return { ok: false, error: amount.error };

  let toAmount: string | null = null;
  if (from.currency_code !== to.currency_code) {
    const parsed = parseAmount(s(fd, 'to_amount'), currencies.get(to.currency_code as string)?.minorUnits ?? 2);
    if (!parsed.ok) return { ok: false, error: parsed.error === 'required' ? 'fx_to_amount_required' : parsed.error };
    toAmount = parsed.value;
  }

  const { error } = await supabase.rpc('create_transfer', {
    p_id: isUuid(clientId) ? clientId : crypto.randomUUID(),
    p_from_account: fromId,
    p_to_account: toId,
    p_from_amount: amount.value,
    p_date: date,
    p_to_amount: toAmount,
    p_purpose: to.type === 'credit_card' ? 'card_payment' : 'transfer',
    p_description: s(fd, 'description').slice(0, 200) || null,
  });
  if (error) return { ok: false, error: errorKey(error) };
  revalidatePath('/', 'layout');
  return { ok: true, message: 'saved' };
}

/** Soft delete. Transfer legs are removed together through delete_transfer. */
export async function deleteTransaction(fd: FormData): Promise<void> {
  const id = s(fd, 'id');
  if (!isUuid(id)) return;
  const supabase = await createClient();
  const { data: txn } = await supabase.from('transactions').select('version, transfer_id').eq('id', id).maybeSingle();
  if (!txn) return;
  if (txn.transfer_id) {
    const { data: tr } = await supabase.from('transfers').select('version').eq('id', txn.transfer_id).maybeSingle();
    if (tr) await supabase.rpc('delete_transfer', { p_id: txn.transfer_id, p_version: tr.version });
  } else {
    await supabase.from('transactions').update({ deleted_at: new Date().toISOString(), version: txn.version }).eq('id', id);
  }
  revalidatePath('/', 'layout');
}
