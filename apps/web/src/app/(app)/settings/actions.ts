'use server';
import { revalidatePath } from 'next/cache';
import { createClient } from '@/lib/supabase/server';
import { getCurrencies } from '@/lib/data';
import { errorKey, type FormState } from '@/lib/errors';

export async function saveReportingCurrency(_: FormState, fd: FormData): Promise<FormState> {
  const currency = typeof fd.get('reporting_currency') === 'string' ? (fd.get('reporting_currency') as string) : '';
  if (!(await getCurrencies()).has(currency)) return { ok: false, error: 'required' };
  const supabase = await createClient();
  const { data: row } = await supabase.from('user_settings').select('id, version').maybeSingle();
  if (!row) return { ok: false, error: 'generic' };
  const { error } = await supabase.from('user_settings').update({ reporting_currency: currency, version: row.version }).eq('id', row.id);
  if (error) return { ok: false, error: errorKey(error) };
  revalidatePath('/', 'layout');
  return { ok: true, message: 'saved' };
}
