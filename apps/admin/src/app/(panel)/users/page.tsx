import Link from 'next/link';
import { rpc, type Plan, type UserRow } from '@/lib/admin';
import { date, dateTime, errorText, isFuture } from '@/lib/format';
import { Empty, ErrorBox, PageHead, Pager, StatusBadge } from '@/components/ui';

export const metadata = { title: 'Users - ProMoney Admin' };

const FILTERS: [string, string][] = [
  ['', 'Everyone'], ['banned', 'Blocked'], ['unconfirmed', 'Email not confirmed'], ['admins', 'Admins'],
  ['deleting', 'Deletion scheduled'], ['expiring', 'Plan ends in 7 days'], ['expired', 'Plan expired'],
];
const LIMIT = 50;

export default async function UsersPage({ searchParams }: {
  searchParams: Promise<{ q?: string; plan?: string; filter?: string; offset?: string; deleted?: string }>;
}) {
  const sp = await searchParams;
  const offset = Math.max(0, Number.parseInt(sp.offset ?? '0', 10) || 0);
  let data: { total: number; rows: UserRow[] };
  let plans: Plan[];
  try {
    [data, plans] = await Promise.all([
      rpc<{ total: number; rows: UserRow[] }>('admin_list_users', {
        p_search: sp.q || null, p_plan: sp.plan || null, p_filter: sp.filter || null, p_limit: LIMIT, p_offset: offset,
      }),
      rpc<Plan[]>('admin_list_plans'),
    ]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }

  return (
    <>
      <PageHead title="Users" sub="Search by email, name or user id. Open a user to manage the account, plan and features." />
      {sp.deleted && <p role="status" className="rounded-control border border-good/40 bg-good/10 p-3 text-sm text-good">The user was deleted.</p>}

      <form className="card flex flex-wrap items-end gap-3" method="get">
        <div className="min-w-[220px] flex-1">
          <label className="label" htmlFor="q">Search</label>
          <input id="q" name="q" defaultValue={sp.q ?? ''} className="input" placeholder="Email, name or id" />
        </div>
        <div>
          <label className="label" htmlFor="plan">Plan</label>
          <select id="plan" name="plan" defaultValue={sp.plan ?? ''} className="input">
            <option value="">All plans</option>
            {plans.map((p) => <option key={p.id} value={p.code}>{p.name}</option>)}
          </select>
        </div>
        <div>
          <label className="label" htmlFor="filter">Show</label>
          <select id="filter" name="filter" defaultValue={sp.filter ?? ''} className="input">
            {FILTERS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
          </select>
        </div>
        <button className="btn-primary" type="submit">Search</button>
        {(sp.q || sp.plan || sp.filter) && <Link className="btn-ghost" href="/users">Clear</Link>}
      </form>

      <div className="card overflow-x-auto p-0 md:p-0">
        {data.rows.length === 0 ? <div className="p-4"><Empty>No users match.</Empty></div> : (
          <table className="table min-w-[820px]">
            <thead>
              <tr><th>User</th><th>Plan</th><th>Joined</th><th>Last sign-in</th><th>Status</th></tr>
            </thead>
            <tbody>
              {data.rows.map((u) => (
                <tr key={u.id} className="hover:bg-surface2/50">
                  <td>
                    <Link href={`/users/${u.id}`} className="font-medium text-fg hover:underline">{u.email}</Link>
                    <p className="text-xs text-muted">{u.name || 'No name yet'}</p>
                  </td>
                  <td>
                    <span className="text-fg">{u.plan_name}</span>{' '}
                    {u.plan_status !== 'active' && <StatusBadge status={u.plan_status} />}
                    {u.plan_expires_at && <p className="text-xs text-muted">Until {date(u.plan_expires_at)}</p>}
                  </td>
                  <td className="num">{date(u.created_at)}</td>
                  <td className="num">{dateTime(u.last_sign_in_at)}</td>
                  <td className="space-x-1 space-y-1">
                    {isFuture(u.banned_until) && <span className="badge-bad">Blocked</span>}
                    {!u.email_confirmed_at && <span className="badge-warn">Unconfirmed</span>}
                    {u.is_admin && <span className="badge-info">Admin</span>}
                    {u.deletion_scheduled_for && <span className="badge-bad">Deleting</span>}
                    {!u.onboarded && <span className="badge-muted">Setup not done</span>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <Pager base="/users" params={{ q: sp.q, plan: sp.plan, filter: sp.filter }} offset={offset} limit={LIMIT} total={data.total} />
    </>
  );
}
