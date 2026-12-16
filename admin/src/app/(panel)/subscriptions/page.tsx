import Link from 'next/link';
import { rpc, type SubscriptionRow } from '@/lib/admin';
import { date, dateTime, errorText } from '@/lib/format';
import { Empty, ErrorBox, PageHead, Pager, StatusBadge } from '@/components/ui';

export const metadata = { title: 'Subscriptions - ProMoney Admin' };

const TABS: [string, string][] = [['', 'All assigned'], ['expiring', 'Ending in 7 days'], ['expired', 'Ended'], ['trial', 'On trial']];
const LIMIT = 100;

export default async function SubscriptionsPage({ searchParams }: { searchParams: Promise<{ filter?: string; offset?: string }> }) {
  const sp = await searchParams;
  const filter = TABS.some(([v]) => v === sp.filter) ? sp.filter ?? '' : '';
  const offset = Math.max(0, Number.parseInt(sp.offset ?? '0', 10) || 0);
  let data: { total: number; rows: SubscriptionRow[] };
  try {
    data = await rpc('admin_list_subscriptions', { p_filter: filter || null, p_limit: LIMIT, p_offset: offset });
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  return (
    <>
      <PageHead title="Subscriptions" sub="Users with an assigned plan. To give or change a plan, open the user. Users not listed are on the default plan." />
      <nav aria-label="Filter" className="flex flex-wrap gap-2">
        {TABS.map(([v, l]) => (
          <Link key={v} href={v ? `/subscriptions?filter=${v}` : '/subscriptions'} aria-current={filter === v ? 'page' : undefined}
                className={filter === v ? 'btn-primary' : 'btn-ghost'}>{l}</Link>
        ))}
      </nav>
      <div className="card overflow-x-auto p-0 md:p-0">
        {data.rows.length === 0 ? <div className="p-4"><Empty>Nothing here.</Empty></div> : (
          <table className="table min-w-[760px]">
            <thead><tr><th>User</th><th>Plan</th><th>Status</th><th>Started</th><th>Ends</th><th>Note</th></tr></thead>
            <tbody>
              {data.rows.map((r) => (
                <tr key={r.user_id}>
                  <td><Link className="text-fg hover:underline" href={`/users/${r.user_id}`}>{r.email}</Link>
                    <p className="text-xs text-muted">{r.name || ''}</p></td>
                  <td className="text-fg">{r.plan}</td>
                  <td><StatusBadge status={r.expires_at && new Date(r.expires_at) <= new Date() ? 'expired' : r.status} /></td>
                  <td className="num">{date(r.started_at)}</td>
                  <td className="num">{r.expires_at ? dateTime(r.expires_at) : 'No end date'}</td>
                  <td className="text-xs">{r.note || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <Pager base="/subscriptions" params={{ filter: filter || undefined }} offset={offset} limit={LIMIT} total={data.total} />
    </>
  );
}
