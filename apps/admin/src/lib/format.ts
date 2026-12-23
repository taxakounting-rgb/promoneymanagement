// Formatting and input checks shared by pages and actions. Money stays a decimal string end to end.

const MESSAGES: Record<string, string> = {
  not_admin: 'Your account does not have permission for this.',
  not_authenticated: 'Please sign in again.',
  user_not_found: 'No user with that email.',
  plan_not_found: 'That plan no longer exists.',
  feature_not_found: 'That feature no longer exists.',
  cannot_ban_self: 'You cannot block your own account.',
  cannot_ban_owner: 'An owner cannot be blocked.',
  cannot_delete_self: 'You cannot delete your own account here.',
  cannot_delete_owner: 'An owner cannot be deleted. Change their role first.',
  cannot_change_self: 'You cannot change your own role.',
  owner_only: 'Only an owner can do this for another owner.',
  password_length: 'The password must be 8 to 72 characters.',
  confirm_mismatch: 'The email you typed does not match.',
  reason_required: 'Write a short reason (5 characters or more).',
  invalid_amount: 'Enter a valid amount.',
  invalid_role: 'Choose a valid role.',
  invalid_action: 'That action is not allowed.',
  invalid_name: 'Enter a name of 1 to 100 characters.',
  invalid_version: 'Versions look like 0.9.0.',
  setting_type_mismatch: 'That value has the wrong type for this setting.',
  default_plan_must_stay_active: 'The default plan must stay active.',
  signups_closed: 'Sign-ups are closed.',
  setting_not_found: 'That setting no longer exists.',
  platform_not_found: 'That platform is not set up.',
  payment_not_found: 'That payment no longer exists.',
  announcement_not_found: 'That announcement no longer exists.',
  invalid_audience: 'Choose who should see the announcement.',
  no_users_selected: 'Select at least one user.',
  too_many_users: 'Select 500 users or fewer at a time.',
  note_empty: 'Write the note first.',
  note_not_found: 'That note no longer exists.',
  feature_disabled: 'This feature is switched off for this account.',
};

/** Turns a database error into a sentence for the admin. */
export function errorText(message: string | undefined | null): string {
  if (!message) return 'Something went wrong. Please try again.';
  if (MESSAGES[message]) return MESSAGES[message];
  if (message.includes('plan_payments_reference_check')) return 'The reference looks like a card number. Never store card numbers.';
  if (message.includes('duplicate key') && message.includes('code')) return 'A plan with that code already exists.';
  if (message.includes('violates check constraint')) return 'One of the values is not allowed.';
  return message;
}

/** One CSV cell: quoted when needed, and guarded so spreadsheet apps never run it as a formula. */
export function csvCell(v: unknown): string {
  if (v === null || v === undefined) return '';
  let s = typeof v === 'object' ? JSON.stringify(v) : String(v);
  if (/^[=+\-@\t\r]/.test(s) && !/^-?\d+(\.\d+)?$/.test(s)) s = `'${s}`;
  return /[",\n\r]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function toCsv(header: string[], rows: unknown[][]): string {
  return [header, ...rows].map((r) => r.map(csvCell).join(',')).join('\r\n') + '\r\n';
}

/** "999.50" -> "999.50", "1234567.5" -> "1,234,567.50". Works on the string, never a float. */
export function groupAmount(value: string | null | undefined): string {
  if (value === null || value === undefined || value === '') return '-';
  const neg = value.startsWith('-');
  const [intPart = '0', frac = ''] = (neg ? value.slice(1) : value).split('.');
  const grouped = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  const dec = frac.length === 0 ? '' : '.' + (frac.length < 2 ? frac.padEnd(2, '0') : frac);
  return (neg ? '-' : '') + grouped + dec;
}

export function money(amount: string | null | undefined, currency?: string | null): string {
  return `${currency ?? ''} ${groupAmount(amount)}`.trim();
}

/** Accepts 0 to 2 decimal places, up to 13 digits before the point. */
export function isAmount(value: string): boolean {
  return /^\d{1,13}(\.\d{1,2})?$/.test(value.trim());
}

const DT = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Karachi',
});
const D = new Intl.DateTimeFormat('en-GB', { day: '2-digit', month: 'short', year: 'numeric', timeZone: 'Asia/Karachi' });

export function dateTime(v: string | null | undefined): string {
  if (!v) return '-';
  const d = new Date(v);
  return Number.isNaN(d.getTime()) ? '-' : DT.format(d);
}

export function date(v: string | null | undefined): string {
  if (!v) return '-';
  const d = new Date(v.length === 10 ? `${v}T12:00:00+05:00` : v);
  return Number.isNaN(d.getTime()) ? '-' : D.format(d);
}

/** A date picked in the panel ("2026-12-31") means the end of that day in Pakistan. */
export function endOfDayPk(day: string): string | null {
  return /^\d{4}-\d{2}-\d{2}$/.test(day) ? `${day}T23:59:59+05:00` : null;
}

/** For <input type="date"> default values. */
export function dayInput(v: string | null | undefined): string {
  if (!v) return '';
  const d = new Date(v);
  if (Number.isNaN(d.getTime())) return '';
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Karachi' }).format(d);
}

export function isFuture(v: string | null | undefined): boolean {
  return !!v && new Date(v).getTime() > Date.now();
}

export const ROLE_RANK: Record<string, number> = { support: 1, admin: 2, owner: 3 };
export function can(role: string | null | undefined, min: 'support' | 'admin' | 'owner'): boolean {
  return (ROLE_RANK[role ?? ''] ?? 0) >= ROLE_RANK[min]!;
}
