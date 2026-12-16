import 'server-only';
import { cache } from 'react';
import { createClient } from './supabase';

export type Role = 'owner' | 'admin' | 'support';
export type Whoami = { user_id: string; role: Role; email: string };

export class AdminError extends Error {}

/** Calls a database function as the signed-in admin. The database checks the role. */
export async function rpc<T>(fn: string, args: Record<string, unknown> = {}): Promise<T> {
  const supabase = await createClient();
  const { data, error } = await supabase.rpc(fn, args);
  if (error) throw new AdminError(error.message);
  return data as T;
}

/** The signed-in admin, or null when the account is not an admin (cached per request). */
export const whoami = cache(async (): Promise<Whoami | null> => {
  try {
    return await rpc<Whoami>('admin_whoami');
  } catch {
    return null;
  }
});

// ---- Shapes returned by the admin_* functions -------------------------------------------

export type Stats = {
  users_total: number; signups_today: number; signups_7d: number; signups_30d: number;
  active_7d: number | null; banned: number | null; onboarded: number; scheduled_deletion: number; admins: number;
  by_plan: { code: string; name: string; users: number }[];
  expiring_7d: number;
  revenue_this_month: { currency: string; amount: string }[];
  signups_by_day: { day: string; n: number }[];
  open_announcements: number;
};

export type UserRow = {
  id: string; email: string; name: string | null; created_at: string; last_sign_in_at: string | null;
  email_confirmed_at: string | null; banned_until: string | null; plan_code: string; plan_name: string;
  plan_status: string; plan_expires_at: string | null; is_admin: boolean; onboarded: boolean;
  deletion_scheduled_for: string | null;
};

export type Payment = {
  id: string; user_id?: string | null; email?: string | null; plan: string | null; amount: string; currency: string;
  method: string; status: string; reference: string; paid_at: string; period_start: string | null;
  period_end: string | null; note: string;
};

export type UserDetail = {
  id: string; email: string; created_at: string;
  auth: { last_sign_in_at: string | null; email_confirmed_at: string | null; banned_until: string | null };
  profile: {
    display_name: string | null; default_currency: string; country_code: string; language: string; timezone: string;
    onboarding_completed_at: string | null; deletion_scheduled_for: string | null; data_cleared_at: string | null;
  } | null;
  admin_role: Role | null;
  plan: { id: string; code: string; name: string; status: string; expires_at: string | null; assigned: boolean };
  subscription: { plan_id: string; status: string; started_at: string; expires_at: string | null; note: string } | null;
  features: Record<string, boolean>;
  overrides: { feature_key: string; enabled: boolean; note: string; expires_at: string | null }[];
  payments: Payment[];
  history: { action: string; status: string; plan: string | null; expires_at: string | null; note: string; created_at: string }[];
  counts: { accounts: number; transactions: number; budgets: number; debts: number; households: number };
  last_transaction_at: string | null;
};

export type Plan = {
  id: string; code: string; name: string; description: string; price: string; currency: string;
  billing_period: string; trial_days: number; is_default: boolean; is_active: boolean; sort_order: number;
  features: Record<string, boolean>; users: number;
};

export type Feature = {
  key: string; name: string; description: string; category: string; enabled_globally: boolean; overrides: number;
};

export type Announcement = {
  id: string; title: string; body: string; level: 'info' | 'success' | 'warning'; audience: 'all' | 'plan' | 'user';
  plan_id: string | null; plan: string | null; user_id: string | null; user_email: string | null;
  starts_at: string; ends_at: string | null; is_active: boolean; created_at: string; reads: number;
};

export type Setting = { key: string; value: unknown; description: string; is_public: boolean; updated_at: string };
export type AppVersion = {
  platform: string; min_supported_version: string; latest_version: string; update_message: string | null;
  store_url: string | null; updated_at: string;
};
export type AdminRow = { user_id: string; email: string; name: string | null; role: Role; created_at: string };
export type AuditRow = {
  id: number; action: string; details: Record<string, unknown>; created_at: string; admin_email: string | null;
  target_user_id: string | null; target_email: string | null;
};
export type SubscriptionRow = {
  user_id: string; email: string; name: string | null; plan: string; plan_code: string; status: string;
  started_at: string; expires_at: string | null; note: string; updated_at: string;
};
export type Financials = {
  accounts: { name: string; type: string; currency: string; balance: string; archived: boolean }[];
  transactions: { date: string; kind: string; amount: string; currency: string; description: string | null; account: string | null; category: string | null }[];
  budgets: { name: string; period: string; limit: string | null; currency: string }[];
  debts: { counterparty: string; direction: string; outstanding: string; currency: string; status: string }[];
  bills: { name: string; type: string; amount: string | null; currency: string; status: string }[];
  subscriptions: { name: string; amount: string; currency: string; status: string }[];
};
