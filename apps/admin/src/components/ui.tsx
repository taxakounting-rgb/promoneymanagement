import Link from 'next/link';

export function PageHead({ title, sub, children }: { title: string; sub?: string; children?: React.ReactNode }) {
  return (
    <header className="flex flex-wrap items-end justify-between gap-3">
      <div>
        <h1 className="h1">{title}</h1>
        {sub && <p className="muted mt-1 max-w-2xl">{sub}</p>}
      </div>
      {children}
    </header>
  );
}

export function Stat({ label, value, hint, href }: { label: string; value: React.ReactNode; hint?: string; href?: string }) {
  const body = (
    <>
      <p className="text-xs font-medium uppercase tracking-wide text-muted">{label}</p>
      <p className="num mt-1 text-2xl font-semibold text-fg">{value}</p>
      {hint && <p className="mt-1 text-xs text-muted">{hint}</p>}
    </>
  );
  return href
    ? <Link href={href} className="card block transition-colors hover:border-control">{body}</Link>
    : <div className="card">{body}</div>;
}

export function Empty({ children }: { children: React.ReactNode }) {
  return <p className="rounded-control border border-dashed border-line p-6 text-center text-sm text-muted">{children}</p>;
}

export function ErrorBox({ message }: { message: string }) {
  return <p role="alert" className="rounded-control border border-bad/40 bg-bad/10 p-4 text-sm text-bad">{message}</p>;
}

export function Section({ title, sub, children, className = '' }: {
  title: string; sub?: string; children: React.ReactNode; className?: string;
}) {
  return (
    <section className={`card min-w-0 space-y-4 ${className}`}>
      <div>
        <h2 className="h2">{title}</h2>
        {sub && <p className="muted mt-0.5">{sub}</p>}
      </div>
      {children}
    </section>
  );
}

export function StatusBadge({ status }: { status: string | null | undefined }) {
  const s = status ?? '';
  const cls = ['active', 'paid', 'success'].includes(s) ? 'badge-good'
    : ['trial', 'pending', 'info'].includes(s) ? 'badge-info'
    : ['past_due', 'warning', 'refunded'].includes(s) ? 'badge-warn'
    : ['expired', 'cancelled', 'failed', 'blocked'].includes(s) ? 'badge-bad' : 'badge-muted';
  return <span className={`${cls} capitalize`}>{s.replace(/_/g, ' ') || '-'}</span>;
}

/** Previous / next links that keep the other query values. */
export function Pager({ base, params, offset, limit, total }: {
  base: string; params: Record<string, string | undefined>; offset: number; limit: number; total: number;
}) {
  if (total <= limit) return null;
  const href = (o: number) => {
    const q = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => { if (v) q.set(k, v); });
    if (o > 0) q.set('offset', String(o));
    const s = q.toString();
    return s ? `${base}?${s}` : base;
  };
  return (
    <div className="flex items-center justify-between gap-3 text-sm text-muted">
      <span className="num">{offset + 1} - {Math.min(offset + limit, total)} of {total}</span>
      <div className="flex gap-2">
        {offset > 0 && <Link className="btn-ghost" href={href(Math.max(0, offset - limit))}>Previous</Link>}
        {offset + limit < total && <Link className="btn-ghost" href={href(offset + limit)}>Next</Link>}
      </div>
    </div>
  );
}

export function Field({ label, htmlFor, children, hint }: {
  label: string; htmlFor: string; children: React.ReactNode; hint?: string;
}) {
  return (
    <div>
      <label className="label" htmlFor={htmlFor}>{label}</label>
      {children}
      {hint && <p className="mt-1 text-xs text-muted">{hint}</p>}
    </div>
  );
}

export const PAYMENT_METHODS = ['cash', 'bank_transfer', 'jazzcash', 'easypaisa', 'card', 'google_play', 'other'] as const;
export const methodLabel = (m: string) =>
  ({ bank_transfer: 'Bank transfer', jazzcash: 'JazzCash', easypaisa: 'Easypaisa', google_play: 'Google Play' } as Record<string, string>)[m]
  ?? m.charAt(0).toUpperCase() + m.slice(1);

export const ACTION_LABELS: Record<string, string> = {
  set_admin: 'Changed admin access', sign_out_user: 'Signed out user', ban_user: 'Blocked user', unban_user: 'Unblocked user',
  set_password: 'Changed password', confirm_email: 'Confirmed email', update_profile: 'Renamed user',
  send_password_reset: 'Sent reset email', send_magic_link: 'Sent sign-in link', export_users: 'Exported users',
  delete_user: 'Deleted user', view_financial_data: 'Viewed financial data',
  create_plan: 'Created plan', update_plan: 'Edited plan', set_default_plan: 'Changed default plan',
  set_feature_global: 'Switched feature', set_plan_feature: 'Changed plan feature', set_user_feature: 'Changed user feature',
  set_user_plan: 'Changed user plan', clear_user_plan: 'Removed user plan', record_payment: 'Recorded payment',
  update_payment: 'Changed payment status', create_announcement: 'Created announcement',
  update_announcement: 'Edited announcement', delete_announcement: 'Deleted announcement',
  set_config: 'Changed setting', set_app_version: 'Changed app version rules',
  export_payments: 'Exported payments', add_user_note: 'Added note', delete_user_note: 'Deleted note',
  bulk_set_plan: 'Bulk: changed plan', bulk_clear_plan: 'Bulk: default plan', bulk_ban: 'Bulk: blocked',
  bulk_unban: 'Bulk: unblocked', bulk_sign_out: 'Bulk: signed out', bulk_set_feature: 'Bulk: changed feature',
  bulk_confirm_email: 'Bulk: confirmed email',
};
export const actionLabel = (a: string) => ACTION_LABELS[a] ?? a.replace(/_/g, ' ');
