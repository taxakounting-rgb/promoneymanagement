import 'server-only';
import { cache } from 'react';
import { createClient } from './supabase/server';
import { categoryNames, type Locale } from './i18n/dictionaries';
import type { CurrencyMeta } from './money/format';

// Every money column is selected as ::text so values stay exact strings.

export type Account = {
  account_id: string; name: string; type: string; currency_code: string; is_liability: boolean;
  balance: string; pending_outflows: string;
};
export type Category = { id: string; name: string; kind: 'income' | 'expense'; parent_id: string | null; label: string };
export type Txn = {
  id: string; kind: string; status: string; amount: string; currency_code: string; account_amount: string;
  txn_date: string; description: string | null; category_id: string | null; account_id: string;
  transfer_id: string | null; refund_of_id: string | null; version: number;
};

export const getUser = cache(async () => {
  const supabase = await createClient();
  const { data } = await supabase.auth.getUser();
  return data.user;
});

export const getCurrencies = cache(async (): Promise<Map<string, CurrencyMeta>> => {
  const supabase = await createClient();
  const { data } = await supabase.from('currencies').select('code, minor_units, display_decimals').eq('is_active', true).order('sort_order').order('code');
  return new Map((data ?? []).map((c) => [c.code as string, { code: c.code as string, minorUnits: c.minor_units as number, displayDecimals: c.display_decimals as number }]));
});

export const getProfile = cache(async () => {
  const supabase = await createClient();
  const [{ data: profile }, { data: settings }] = await Promise.all([
    supabase.from('profiles').select('display_name, default_currency, timezone, onboarding_completed_at, email_verified_at, version').maybeSingle(),
    supabase.from('user_settings').select('id, reporting_currency, version').maybeSingle(),
  ]);
  return { profile, settings };
});

export const getAccounts = cache(async (): Promise<Account[]> => {
  const supabase = await createClient();
  const { data, error } = await supabase
    .from('account_balances')
    .select('account_id, name, type, currency_code, is_liability, balance::text, pending_outflows::text')
    .is('archived_at', null)
    .order('name');
  if (error) throw error;
  return (data ?? []) as unknown as Account[];
});

export const getCategories = cache(async (locale: Locale): Promise<Category[]> => {
  const supabase = await createClient();
  const { data, error } = await supabase
    .from('categories')
    .select('id, name, kind, parent_id, system_key, name_customized, sort_order')
    .is('deleted_at', null)
    .is('archived_at', null);
  if (error) throw error;
  const rows = (data ?? []).map((c) => ({
    id: c.id as string,
    name: c.name as string,
    kind: c.kind as 'income' | 'expense',
    parent_id: c.parent_id as string | null,
    label: (!c.name_customized && c.system_key && categoryNames[locale][c.system_key as string]) || (c.name as string),
  }));
  // Parents first, children indented after their parent.
  const parents = rows.filter((r) => !r.parent_id).sort((a, b) => a.label.localeCompare(b.label));
  return parents.flatMap((p) => [p, ...rows.filter((r) => r.parent_id === p.id).map((ch) => ({ ...ch, label: `${p.label} › ${ch.label}` }))]);
});

export async function getTransactions(from: string, to: string, limit = 300): Promise<Txn[]> {
  const supabase = await createClient();
  const { data, error } = await supabase
    .from('transactions')
    .select('id, kind, status, amount::text, currency_code, account_amount::text, txn_date, description, category_id, account_id, transfer_id, refund_of_id, version')
    .is('deleted_at', null)
    .gte('txn_date', from)
    .lte('txn_date', to)
    .order('txn_date', { ascending: false })
    .order('created_at', { ascending: false })
    .limit(limit);
  if (error) throw error;
  return (data ?? []) as unknown as Txn[];
}

export async function getRecentTransactions(limit = 10): Promise<Txn[]> {
  const supabase = await createClient();
  const { data, error } = await supabase
    .from('transactions')
    .select('id, kind, status, amount::text, currency_code, account_amount::text, txn_date, description, category_id, account_id, transfer_id, refund_of_id, version')
    .is('deleted_at', null)
    .order('txn_date', { ascending: false })
    .order('created_at', { ascending: false })
    .limit(limit);
  if (error) throw error;
  return (data ?? []) as unknown as Txn[];
}

export type CashFlowRow = { currency_code: string; income: string; expenses: string; refunds: string; net_expenses: string; net_cash_flow: string };
export async function getCashFlow(from: string, to: string): Promise<CashFlowRow[]> {
  const supabase = await createClient();
  const { data, error } = await supabase
    .rpc('cash_flow_summary', { p_from: from, p_to: to })
    .select('currency_code, income::text, expenses::text, refunds::text, net_expenses::text, net_cash_flow::text');
  if (error) throw error;
  return (data ?? []) as unknown as CashFlowRow[];
}

export type NetWorth = { assets: string; liabilities: string; net_worth: string; missing_rates: string[] | null; stale_rates: boolean };
export async function getNetWorth(currency: string): Promise<NetWorth | null> {
  const supabase = await createClient();
  const { data, error } = await supabase
    .rpc('net_worth', { p_currency: currency })
    .select('assets::text, liabilities::text, net_worth::text, missing_rates, stale_rates');
  if (error) throw error;
  return ((data ?? []) as unknown as NetWorth[])[0] ?? null;
}

export type CardSummary = { card_id: string; account_id: string; bank_name: string; card_name: string | null; last4: string | null; currency_code: string; credit_limit: string; outstanding: string; available_credit: string; utilization_pct: string | null };
export async function getCards(): Promise<CardSummary[]> {
  const supabase = await createClient();
  const { data, error } = await supabase
    .from('credit_card_summary')
    .select('card_id, account_id, bank_name, card_name, last4, currency_code, credit_limit::text, outstanding::text, available_credit::text, utilization_pct::text');
  if (error) throw error;
  return (data ?? []) as unknown as CardSummary[];
}

/** First and last day of a YYYY-MM month (calendar dates, no time zones). */
export function monthRange(ym: string): { from: string; to: string } {
  const [y, m] = ym.split('-').map(Number) as [number, number];
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  const mm = String(m).padStart(2, '0');
  return { from: `${y}-${mm}-01`, to: `${y}-${mm}-${String(last).padStart(2, '0')}` };
}

/** Today's date in Pakistan time unless the profile says otherwise (booking dates are local). */
export function todayIn(timeZone = 'Asia/Karachi'): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date());
}
