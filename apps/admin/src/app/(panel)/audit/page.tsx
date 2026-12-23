import Link from 'next/link';
import { rpc, type AuditRow } from '@/lib/admin';
import { dateTime, errorText } from '@/lib/format';
import { ACTION_LABELS, Empty, ErrorBox, PageHead, Pager, actionLabel } from '@/components/ui';

export const metadata = { title: 'Activity log - ProMoney Admin' };
const LIMIT = 100;

function details(d: Record<string, unknown>): string {
  return Object.entries(d ?? {})
    .map(([k, v]) => `${k.replace(/_/g, ' ')}: ${typeof v === 'object' ? JSON.stringify(v) : String(v)}`)
    .join(', ');
}

export default async function AuditPage({ searchParams }: { searchParams: Promise<{ action?: string; offset?: string; q?: string; user?: string }> }) {
  const sp = await searchParams;
  const action = sp.action && ACTION_LABELS[sp.action] ? sp.action : undefined;
  const offset = Math.max(0, Number.parseInt(sp.offset ?? '0', 10) || 0);
  const user = sp.user && /^[0-9a-f-]{36}$/i.test(sp.user) ? sp.user : undefined;
  let rows: AuditRow[];
  try {
    rows = await rpc<AuditRow[]>('admin_audit_log', {
      p_target: user ?? null, p_action: action ?? null, p_limit: LIMIT, p_offset: offset, p_search: sp.q || null,
    });
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const total = offset + rows.length + (rows.length === LIMIT ? 1 : 0);
  return (
    <>
      <PageHead title="Activity log" sub="Every change made from this panel, and every time someone viewed a user's financial data. Entries cannot be edited." />
      <form method="get" className="card flex flex-wrap items-end gap-3">
        <div>
          <label className="label" htmlFor="action">Action</label>
          <select id="action" name="action" defaultValue={action ?? ''} className="input">
            <option value="">All actions</option>
            {Object.entries(ACTION_LABELS).sort((a, b) => a[1].localeCompare(b[1])).map(([k, l]) => <option key={k} value={k}>{l}</option>)}
          </select>
        </div>
        <div className="min-w-[220px] flex-1">
          <label className="label" htmlFor="q">Admin or user email</label>
          <input id="q" name="q" defaultValue={sp.q ?? ''} className="input" />
        </div>
        {user && <input type="hidden" name="user" value={user} />}
        <button className="btn-primary" type="submit">Filter</button>
        {(action || sp.q || user) && <Link href="/audit" className="btn-ghost">Clear</Link>}
      </form>
      <div className="card overflow-x-auto p-0 md:p-0">
        {rows.length === 0 ? <div className="p-4"><Empty>Nothing logged yet.</Empty></div> : (
          <table className="table min-w-[820px]">
            <thead><tr><th>When</th><th>Admin</th><th>Action</th><th>User</th><th>Details</th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td className="num">{dateTime(r.created_at)}</td>
                  <td>{r.admin_email ?? <span className="text-muted">Removed</span>}</td>
                  <td className={r.action === 'view_financial_data' ? 'text-warn' : 'text-fg'}>{actionLabel(r.action)}</td>
                  <td>{r.target_user_id
                    ? (r.target_email ? <Link className="hover:underline" href={`/users/${r.target_user_id}`}>{r.target_email}</Link> : <span className="text-muted">Deleted user</span>)
                    : '-'}</td>
                  <td className="max-w-[360px] break-words text-xs">{details(r.details) || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <Pager base="/audit" params={{ action, q: sp.q, user }} offset={offset} limit={LIMIT} total={total} />
    </>
  );
}
