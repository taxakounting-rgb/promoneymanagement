'use server';

import { revalidatePath } from 'next/cache';
import { redirect } from 'next/navigation';
import { AdminError, rpc, type BulkResult } from '@/lib/admin';
import { endOfDayPk, errorText, isAmount } from '@/lib/format';
import { createClient } from '@/lib/supabase';

export type Result = { ok?: string; error?: string };

const s = (fd: FormData, k: string) => String(fd.get(k) ?? '').trim();
const uuid = (v: string) => /^[0-9a-f-]{36}$/i.test(v) ? v : null;

/** Runs an admin call, refreshes the given pages, and turns errors into a message. */
async function run(fn: () => Promise<unknown>, ok: string, paths: string[]): Promise<Result> {
  try {
    await fn();
  } catch (e) {
    return { error: errorText(e instanceof AdminError || e instanceof Error ? e.message : String(e)) };
  }
  paths.forEach((p) => revalidatePath(p));
  return { ok };
}

// ---- Session -----------------------------------------------------------------------------

export async function signIn(_: Result, fd: FormData): Promise<Result> {
  const email = s(fd, 'email');
  const password = String(fd.get('password') ?? '');
  if (!email || !password) return { error: 'Enter your email and password.' };
  const supabase = await createClient();
  const { error } = await supabase.auth.signInWithPassword({ email, password });
  if (error) return { error: error.message === 'Invalid login credentials' ? 'Wrong email or password.' : error.message };
  redirect('/');
}

export async function signOut(): Promise<void> {
  const supabase = await createClient();
  await supabase.auth.signOut();
  redirect('/login');
}

// ---- Users -------------------------------------------------------------------------------

export async function banUser(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const days = s(fd, 'days');
  if (!uid) return { error: 'Missing user.' };
  const until = days === 'forever'
    ? '2999-12-31T23:59:59+05:00'
    : new Date(Date.now() + Math.max(1, Number.parseInt(days, 10) || 1) * 86_400_000).toISOString();
  return run(() => rpc('admin_set_ban', { p_uid: uid, p_until: until, p_reason: s(fd, 'reason') }),
             'User blocked and signed out.', [`/users/${uid}`, '/users']);
}

export async function unbanUser(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  return run(() => rpc('admin_set_ban', { p_uid: uid, p_until: null, p_reason: '' }), 'User unblocked.',
             [`/users/${uid}`, '/users']);
}

export async function setPassword(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const pw = String(fd.get('password') ?? '');
  if (!uid) return { error: 'Missing user.' };
  if (pw !== String(fd.get('password2') ?? '')) return { error: 'The two passwords do not match.' };
  return run(() => rpc('admin_set_password', { p_uid: uid, p_password: pw }),
             'Password changed. The user is signed out on every phone.', [`/users/${uid}`]);
}

export async function sendReset(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const email = s(fd, 'email');
  if (!uid || !email) return { error: 'Missing user.' };
  try {
    await rpc('admin_note_action', { p_action: 'send_password_reset', p_uid: uid, p_details: {} });
    const supabase = await createClient();
    const redirectTo = process.env.NEXT_PUBLIC_RESET_REDIRECT || 'promoney://auth-callback?next=reset';
    const { error } = await supabase.auth.resetPasswordForEmail(email, { redirectTo });
    if (error) return { error: error.message };
  } catch (e) {
    return { error: errorText(e instanceof Error ? e.message : String(e)) };
  }
  revalidatePath(`/users/${uid}`);
  return { ok: `Reset email sent to ${email}.` };
}

export async function signOutUser(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  return run(() => rpc('admin_sign_out_user', { p_uid: uid }), 'Signed out on every phone.', [`/users/${uid}`]);
}

export async function confirmEmail(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  return run(() => rpc('admin_confirm_email', { p_uid: uid }), 'Email marked as confirmed.', [`/users/${uid}`]);
}

export async function renameUser(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  return run(() => rpc('admin_update_profile', { p_uid: uid, p_display_name: s(fd, 'name') }), 'Name saved.',
             [`/users/${uid}`, '/users']);
}

export async function deleteUser(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  const r = await run(() => rpc('admin_delete_user', { p_uid: uid, p_confirm_email: s(fd, 'confirm') }), '', ['/users', '/']);
  if (r.error) return r;
  redirect('/users?deleted=1');
}

// ---- Notes -------------------------------------------------------------------------------

export async function addNote(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  if (!s(fd, 'body')) return { error: 'Write the note first.' };
  return run(() => rpc('admin_add_user_note', { p_uid: uid, p_body: s(fd, 'body') }), 'Note saved.', [`/users/${uid}`]);
}

export async function deleteNote(_: Result, fd: FormData): Promise<Result> {
  const id = uuid(s(fd, 'id'));
  const uid = uuid(s(fd, 'uid'));
  if (!id) return { error: 'Missing note.' };
  return run(() => rpc('admin_delete_user_note', { p_id: id }), 'Note deleted.', uid ? [`/users/${uid}`] : []);
}

// ---- Bulk actions on many users ------------------------------------------------------------

const BULK = ['set_plan', 'clear_plan', 'ban', 'unban', 'sign_out', 'set_feature', 'confirm_email'] as const;

export async function bulkAction(_: Result, fd: FormData): Promise<Result> {
  const ids = [...new Set(fd.getAll('ids').map(String).filter((v) => uuid(v)))];
  const action = s(fd, 'bulk_action') as (typeof BULK)[number];
  if (ids.length === 0) return { error: 'Select at least one user.' };
  if (ids.length > 500) return { error: 'Select 500 users or fewer at a time.' };
  if (!BULK.includes(action)) return { error: 'Choose what to do.' };
  const args: Record<string, unknown> = { note: 'Bulk action' };
  if (action === 'set_plan') {
    const plan = uuid(s(fd, 'bulk_plan'));
    if (!plan) return { error: 'Choose a plan.' };
    args.plan_id = plan;
    args.status = 'active';
    if (s(fd, 'bulk_expires')) {
      const until = endOfDayPk(s(fd, 'bulk_expires'));
      if (!until) return { error: 'Pick a valid end date.' };
      args.expires_at = until;
    }
  }
  if (action === 'ban') {
    const days = s(fd, 'bulk_days');
    args.until = days === 'forever'
      ? '2999-12-31T23:59:59+05:00'
      : new Date(Date.now() + Math.max(1, Number.parseInt(days, 10) || 1) * 86_400_000).toISOString();
    args.reason = s(fd, 'bulk_reason');
  }
  if (action === 'set_feature') {
    if (!s(fd, 'bulk_feature')) return { error: 'Choose a feature.' };
    const mode = s(fd, 'bulk_mode');
    args.feature = s(fd, 'bulk_feature');
    args.enabled = mode === 'on' ? true : mode === 'off' ? false : null;
  }
  let r: BulkResult;
  try {
    r = await rpc<BulkResult>('admin_bulk_action', { p_uids: ids, p_action: action, p_args: args });
  } catch (e) {
    return { error: errorText(e instanceof Error ? e.message : String(e)) };
  }
  revalidatePath('/users');
  revalidatePath('/');
  if (r.failed.length === 0) return { ok: `Done for ${r.done} user${r.done === 1 ? '' : 's'}.` };
  const first = errorText(r.failed[0]!.error);
  return r.done === 0
    ? { error: `Nothing changed. ${first}` }
    : { ok: `Done for ${r.done}. ${r.failed.length} skipped: ${first}` };
}

// ---- Plans for a user --------------------------------------------------------------------

export async function setUserPlan(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const plan = uuid(s(fd, 'plan'));
  if (!uid || !plan) return { error: 'Choose a plan.' };
  const until = s(fd, 'expires') ? endOfDayPk(s(fd, 'expires')) : null;
  if (s(fd, 'expires') && !until) return { error: 'Pick a valid end date.' };
  return run(() => rpc('admin_set_user_plan', { p_uid: uid, p_plan: plan, p_status: s(fd, 'status') || 'active',
                                                p_expires_at: until, p_note: s(fd, 'note') }),
             'Plan saved.', [`/users/${uid}`, '/users', '/subscriptions']);
}

export async function clearUserPlan(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  return run(() => rpc('admin_clear_user_plan', { p_uid: uid, p_note: s(fd, 'note') }), 'Back on the default plan.',
             [`/users/${uid}`, '/users', '/subscriptions']);
}

export async function setUserFeature(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const key = s(fd, 'key');
  const mode = s(fd, 'mode');
  if (!uid || !key) return { error: 'Missing feature.' };
  const enabled = mode === 'on' ? true : mode === 'off' ? false : null;
  const until = s(fd, 'expires') ? endOfDayPk(s(fd, 'expires')) : null;
  return run(() => rpc('admin_set_user_feature', { p_uid: uid, p_key: key, p_enabled: enabled,
                                                   p_note: s(fd, 'note'), p_expires_at: until }),
             enabled === null ? 'Override removed: the plan decides.' : 'Override saved.', [`/users/${uid}`]);
}

// ---- Payments ----------------------------------------------------------------------------

export async function recordPayment(_: Result, fd: FormData): Promise<Result> {
  const uid = uuid(s(fd, 'uid'));
  const amount = s(fd, 'amount');
  if (!uid) return { error: 'Missing user.' };
  if (!isAmount(amount)) return { error: 'Enter the amount like 1500 or 1500.50.' };
  const paid = s(fd, 'paid_at');
  return run(() => rpc('admin_record_payment', {
    p_uid: uid, p_plan: uuid(s(fd, 'plan')), p_amount: amount, p_currency: s(fd, 'currency') || 'PKR',
    p_method: s(fd, 'method') || 'other', p_status: s(fd, 'status') || 'paid', p_reference: s(fd, 'reference'),
    p_paid_at: paid ? `${paid}T12:00:00+05:00` : null,
    p_period_start: s(fd, 'period_start') || null, p_period_end: s(fd, 'period_end') || null,
    p_note: s(fd, 'note'), p_extend_plan: fd.get('extend') === 'on',
  }), 'Payment recorded.', [`/users/${uid}`, '/payments', '/subscriptions', '/']);
}

export async function setPaymentStatus(_: Result, fd: FormData): Promise<Result> {
  const id = uuid(s(fd, 'id'));
  if (!id) return { error: 'Missing payment.' };
  return run(() => rpc('admin_update_payment_status', { p_id: id, p_status: s(fd, 'status'), p_note: null }),
             'Payment updated.', ['/payments']);
}

// ---- Plans and features ------------------------------------------------------------------

export async function savePlan(_: Result, fd: FormData): Promise<Result> {
  const price = s(fd, 'price') || '0';
  if (!isAmount(price)) return { error: 'Enter the price like 499 or 499.99.' };
  if (!s(fd, 'id') && !/^[a-z][a-z0-9_]{1,31}$/.test(s(fd, 'code'))) {
    return { error: 'Code: lowercase letters, digits and _ (for example "pro" or "family_plus").' };
  }
  if (!s(fd, 'name')) return { error: 'Enter a name.' };
  return run(() => rpc('admin_save_plan', {
    p_id: uuid(s(fd, 'id')), p_code: s(fd, 'code'), p_name: s(fd, 'name'), p_description: s(fd, 'description'),
    p_price: price, p_currency: s(fd, 'currency') || 'PKR', p_billing_period: s(fd, 'billing_period') || 'monthly',
    p_trial_days: Number.parseInt(s(fd, 'trial_days') || '0', 10) || 0, p_is_active: fd.get('is_active') === 'on',
    p_sort_order: Number.parseInt(s(fd, 'sort_order') || '0', 10) || 0,
  }), 'Plan saved.', ['/plans', '/features']);
}

export async function setDefaultPlan(_: Result, fd: FormData): Promise<Result> {
  const id = uuid(s(fd, 'id'));
  if (!id) return { error: 'Missing plan.' };
  return run(() => rpc('admin_set_default_plan', { p_id: id }), 'Default plan changed.', ['/plans']);
}

export async function setFeatureGlobal(_: Result, fd: FormData): Promise<Result> {
  const on = s(fd, 'enabled') === 'true';
  return run(() => rpc('admin_set_feature_global', { p_key: s(fd, 'key'), p_enabled: on }),
             on ? 'Feature switched on.' : 'Feature switched off for everyone.', ['/features']);
}

export async function setPlanFeature(_: Result, fd: FormData): Promise<Result> {
  const plan = uuid(s(fd, 'plan'));
  if (!plan) return { error: 'Missing plan.' };
  return run(() => rpc('admin_set_plan_feature', { p_plan: plan, p_key: s(fd, 'key'), p_enabled: s(fd, 'enabled') === 'true' }),
             'Saved.', ['/features', '/plans']);
}

// ---- Announcements -----------------------------------------------------------------------

export async function saveAnnouncement(_: Result, fd: FormData): Promise<Result> {
  const audience = s(fd, 'audience') || 'all';
  const title = s(fd, 'title');
  if (!title) return { error: 'Enter a title.' };
  let user: string | null = null;
  if (audience === 'user') {
    user = uuid(s(fd, 'user'));
    if (!user) return { error: 'Paste the user id (open the user and copy it).' };
  }
  const starts = s(fd, 'starts');
  const ends = s(fd, 'ends');
  return run(() => rpc('admin_save_announcement', {
    p_id: uuid(s(fd, 'id')), p_title: title, p_body: s(fd, 'body'), p_level: s(fd, 'level') || 'info',
    p_audience: audience, p_plan: audience === 'plan' ? uuid(s(fd, 'plan')) : null, p_user: user,
    p_starts_at: starts ? `${starts}T00:00:00+05:00` : null, p_ends_at: ends ? endOfDayPk(ends) : null,
    p_is_active: fd.get('is_active') === 'on',
  }), 'Announcement saved.', ['/announcements']);
}

export async function deleteAnnouncement(_: Result, fd: FormData): Promise<Result> {
  const id = uuid(s(fd, 'id'));
  if (!id) return { error: 'Missing announcement.' };
  return run(() => rpc('admin_delete_announcement', { p_id: id }), 'Announcement deleted.', ['/announcements']);
}

// ---- Settings, versions, admins ----------------------------------------------------------

export async function saveSetting(_: Result, fd: FormData): Promise<Result> {
  const key = s(fd, 'key');
  const type = s(fd, 'type');
  let value: unknown;
  if (type === 'boolean') value = fd.get('value') === 'on';
  else if (type === 'number') {
    if (!/^\d{1,9}$/.test(s(fd, 'value'))) return { error: 'Enter a whole number.' };
    value = Number.parseInt(s(fd, 'value'), 10);
  } else value = String(fd.get('value') ?? '');
  return run(() => rpc('admin_set_config', { p_key: key, p_value: value }), 'Setting saved.', ['/settings', '/']);
}

export async function saveAppVersion(_: Result, fd: FormData): Promise<Result> {
  return run(() => rpc('admin_set_app_version', {
    p_platform: s(fd, 'platform'), p_min: s(fd, 'min'), p_latest: s(fd, 'latest'),
    p_message: s(fd, 'message'), p_store_url: s(fd, 'store_url'),
  }), 'Version rules saved.', ['/settings']);
}

export async function setAdmin(_: Result, fd: FormData): Promise<Result> {
  const role = s(fd, 'role');
  return run(() => rpc('admin_set_admin', { p_email: s(fd, 'email'), p_role: role === 'remove' ? null : role }),
             role === 'remove' ? 'Admin access removed.' : 'Admin saved.', ['/admins']);
}

// ---- Financial data (logged with a reason) -----------------------------------------------

export type FinResult = Result & { data?: import('@/lib/admin').Financials };

export async function viewFinancials(_: FinResult, fd: FormData): Promise<FinResult> {
  const uid = uuid(s(fd, 'uid'));
  if (!uid) return { error: 'Missing user.' };
  try {
    const data = await rpc<import('@/lib/admin').Financials>('admin_user_financials', { p_uid: uid, p_reason: s(fd, 'reason') });
    return { ok: 'Shown. This view is recorded in the activity log.', data };
  } catch (e) {
    return { error: errorText(e instanceof Error ? e.message : String(e)) };
  }
}
