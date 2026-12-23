import Link from 'next/link';
import { rpc, type Stats } from '@/lib/admin';
import { date, errorText, money } from '@/lib/format';
import { ErrorBox, PageHead, Section, Stat } from '@/components/ui';

export const metadata = { title: 'Dashboard - ProMoney Admin' };

export default async function Dashboard() {
  let st: Stats;
  try {
    st = await rpc<Stats>('admin_stats');
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const max = Math.max(1, ...st.signups_by_day.map((d) => d.n));
  const total30 = st.signups_by_day.reduce((a, d) => a + d.n, 0);
  return (
    <>
      <PageHead title="Dashboard" sub="Live numbers from the database. Times are Pakistan time." />
      {(st.maintenance_mode || !st.signups_open || st.features_off > 0) && (
        <div role="status" className="flex flex-wrap gap-2">
          {st.maintenance_mode && <Link href="/settings" className="badge-bad">Maintenance mode is on</Link>}
          {!st.signups_open && <Link href="/settings" className="badge-warn">Sign-ups are closed</Link>}
          {st.features_off > 0 && <Link href="/features" className="badge-warn">{st.features_off} feature{st.features_off === 1 ? '' : 's'} off for everyone</Link>}
        </div>
      )}

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Users" value={st.users_total} hint={`${st.onboarded} finished setup`} href="/users" />
        <Stat label="New today" value={st.signups_today} hint={`${st.signups_7d} this week, ${st.signups_30d} in 30 days`} />
        <Stat label="Active in 7 days" value={st.active_7d ?? '-'} hint={`${st.active_today} today, ${st.active_30d} in 30 days`} href="/users?filter=active7" />
        <Stat label="Paying users" value={st.paying} hint="On a paid plan now" href="/revenue" />
        <Stat label="Plans ending soon" value={st.expiring_7d} hint="In the next 7 days" href="/subscriptions?filter=expiring" />
        <Stat label="Blocked" value={st.banned ?? '-'} href="/users?filter=banned" />
        <Stat label="Deletion scheduled" value={st.scheduled_deletion} href="/users?filter=deleting" />
        <Stat label="Email not confirmed" value={st.unconfirmed} href="/users?filter=unconfirmed" />
        <Stat label="Setup not finished" value={st.users_total - st.onboarded} href="/users?filter=not_onboarded" />
        <Stat label="Live announcements" value={st.open_announcements} href="/announcements" />
        <Stat label="Admins" value={st.admins} href="/admins" />
      </div>

      <div className="grid gap-5 lg:grid-cols-3">
        <Section title="Sign-ups, last 30 days" sub={`${total30} new accounts`} className="lg:col-span-2">
          <div className="flex h-40 items-end gap-[3px]" role="img"
               aria-label={`Daily sign-ups for the last 30 days, highest ${max} in a day`}>
            {st.signups_by_day.map((d) => (
              <div key={d.day} className="group relative flex h-full flex-1 items-end">
                <div className="w-full rounded-t-[3px] bg-brand/80 group-hover:bg-brand"
                     style={{ height: `${d.n === 0 ? 2 : Math.max(6, (d.n / max) * 100)}%`, opacity: d.n === 0 ? 0.35 : 1 }} />
                <span className="pointer-events-none absolute -top-7 left-1/2 hidden -translate-x-1/2 whitespace-nowrap rounded bg-surface2 px-2 py-0.5 text-xs text-fg group-hover:block">
                  {date(d.day)}: {d.n}
                </span>
              </div>
            ))}
          </div>
          <div className="flex justify-between text-xs text-muted">
            <span>{date(st.signups_by_day[0]?.day)}</span><span>Today</span>
          </div>
        </Section>

        <div className="space-y-5">
          <Section title="Users by plan">
            <ul className="space-y-2">
              {st.by_plan.map((p) => (
                <li key={p.code} className="flex items-center justify-between text-sm">
                  <Link className="text-fg2 hover:text-fg" href={`/users?plan=${p.code}`}>{p.name}</Link>
                  <span className="num text-fg">{p.users}</span>
                </li>
              ))}
            </ul>
          </Section>
          <Section title="Payments this month" sub="Paid payments recorded by admins">
            {st.revenue_this_month.length === 0
              ? <p className="muted">None recorded yet.</p>
              : <ul className="space-y-1">{st.revenue_this_month.map((r) => (
                  <li key={r.currency} className="num text-lg font-semibold text-fg">{money(r.amount, r.currency)}</li>
                ))}</ul>}
            <Link href="/revenue" className="text-sm text-[#9DB8FF] hover:underline">Revenue report</Link>
          </Section>
          <Section title="Newest users">
            {st.recent_signups.length === 0 ? <p className="muted">No users yet.</p> : (
              <ul className="space-y-2 text-sm">
                {st.recent_signups.map((u) => (
                  <li key={u.id} className="flex items-center justify-between gap-2">
                    <Link href={`/users/${u.id}`} className="truncate text-fg2 hover:text-fg" title={u.email}>{u.name || u.email}</Link>
                    <span className="num shrink-0 text-xs text-muted">{date(u.created_at)}</span>
                  </li>
                ))}
              </ul>
            )}
          </Section>
        </div>
      </div>
    </>
  );
}
