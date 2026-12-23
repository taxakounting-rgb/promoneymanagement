import Link from 'next/link';
import { rpc, type Revenue } from '@/lib/admin';
import { errorText, groupAmount, money } from '@/lib/format';
import { Empty, ErrorBox, PageHead, Section, Stat, methodLabel } from '@/components/ui';

export const metadata = { title: 'Revenue - ProMoney Admin' };

const RANGES = [3, 6, 12, 24];
const MONTH = new Intl.DateTimeFormat('en-GB', { month: 'short', year: '2-digit', timeZone: 'UTC' });
const monthLabel = (m: string) => MONTH.format(new Date(`${m}-15T00:00:00Z`));

/** Every month in the range, so months with no payments show as empty bars. */
function monthsBack(n: number): string[] {
  const now = new Date(new Date().toLocaleString('en-US', { timeZone: 'Asia/Karachi' }));
  const out: string[] = [];
  for (let i = n - 1; i >= 0; i--) {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1);
    out.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`);
  }
  return out;
}

/** Decimal string to whole cents, without going through a float. */
function cents(v: string): bigint {
  const [i = '0', f = ''] = v.split('.');
  return BigInt(i + f.padEnd(2, '0').slice(0, 2));
}

/** Bar height in percent (one decimal). */
function ratio(a: string, max: bigint): number {
  return max === BigInt(0) ? 0 : Number((cents(a) * BigInt(1000)) / max) / 10;
}

export default async function RevenuePage({ searchParams }: { searchParams: Promise<{ months?: string }> }) {
  const sp = await searchParams;
  const months = RANGES.includes(Number(sp.months)) ? Number(sp.months) : 12;
  let r: Revenue;
  try {
    r = await rpc<Revenue>('admin_revenue', { p_months: months });
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const currencies = [...new Set(r.by_month.map((x) => x.currency))];
  const range = monthsBack(months);

  return (
    <>
      <PageHead title="Revenue" sub="From payments recorded in this panel. Refunded, failed and pending payments are not counted as revenue.">
        <nav aria-label="Range" className="flex gap-1">
          {RANGES.map((m) => (
            <Link key={m} href={`/revenue?months=${m}`} aria-current={m === months ? 'page' : undefined}
                  className={m === months ? 'btn-primary' : 'btn-ghost'}>{m} months</Link>
          ))}
        </nav>
      </PageHead>

      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Paying users" value={r.paying_users} hint={`${r.new_paying_30d} new in 30 days`} href="/users?filter=paid" />
        <Stat label="Monthly recurring" value={r.mrr.length === 0 ? '-' : r.mrr.map((m) => money(m.amount, m.currency)).join(', ')}
              hint="Current paid plans, per month" />
        <Stat label="Plans ending in 30 days" value={r.expiring_30d} href="/subscriptions?filter=expiring" />
        <Stat label="Expired in last 30 days" value={r.expired_30d} href="/users?filter=expired" />
        <Stat label="On trial" value={r.trial_users} />
        <Stat label="Pending payments" value={r.pending_payments} href="/payments" />
        {r.totals.map((t) => (
          <Stat key={t.currency} label={`Revenue, ${months} months`} value={money(t.amount ?? '0', t.currency)}
                hint={`${t.payments} payment${t.payments === 1 ? "" : "s"}${t.refunded !== '0.00' ? `, ${money(t.refunded, t.currency)} refunded` : ''}`} />
        ))}
      </div>

      {currencies.length === 0 ? <Empty>No paid payments in this range.</Empty> : currencies.map((cur) => {
        const rows = new Map(r.by_month.filter((x) => x.currency === cur).map((x) => [x.month, x]));
        const max = [...rows.values()].reduce((m, x) => (cents(x.amount) > m ? cents(x.amount) : m), BigInt(0));
        return (
          <Section key={cur} title={`By month (${cur})`}>
            <div className="flex h-44 items-end gap-1" role="img" aria-label={`Revenue per month in ${cur}`}>
              {range.map((m) => {
                const row = rows.get(m);
                const pct = row ? Math.max(4, ratio(row.amount, max)) : 1.5;
                return (
                  <div key={m} className="group relative flex h-full flex-1 flex-col items-center justify-end gap-1">
                    <div className="w-full rounded-t-[3px] bg-brand/80 group-hover:bg-brand"
                         style={{ height: `${pct}%`, opacity: row ? 1 : 0.3 }} />
                    <span className="pointer-events-none absolute -top-7 hidden whitespace-nowrap rounded bg-surface2 px-2 py-0.5 text-xs text-fg group-hover:block">
                      {row ? `${groupAmount(row.amount)} (${row.payments})` : 'None'}
                    </span>
                  </div>
                );
              })}
            </div>
            <div className="flex gap-1 text-[10px] text-muted">
              {range.map((m) => <span key={m} className="flex-1 text-center">{monthLabel(m)}</span>)}
            </div>
          </Section>
        );
      })}

      <div className="grid gap-5 lg:grid-cols-2">
        <Section title="By plan">
          {r.by_plan.length === 0 ? <p className="muted">Nothing yet.</p> : (
            <table className="table">
              <thead><tr><th>Plan</th><th className="text-right">Payments</th><th className="text-right">Amount</th></tr></thead>
              <tbody>{r.by_plan.map((x) => (
                <tr key={`${x.plan}-${x.currency}`}><td>{x.plan}</td><td className="num text-right">{x.payments}</td>
                  <td className="num text-right text-fg">{money(x.amount, x.currency)}</td></tr>
              ))}</tbody>
            </table>
          )}
        </Section>
        <Section title="By payment method">
          {r.by_method.length === 0 ? <p className="muted">Nothing yet.</p> : (
            <table className="table">
              <thead><tr><th>Method</th><th className="text-right">Payments</th><th className="text-right">Amount</th></tr></thead>
              <tbody>{r.by_method.map((x) => (
                <tr key={`${x.method}-${x.currency}`}><td>{methodLabel(x.method)}</td><td className="num text-right">{x.payments}</td>
                  <td className="num text-right text-fg">{money(x.amount, x.currency)}</td></tr>
              ))}</tbody>
            </table>
          )}
        </Section>
      </div>
    </>
  );
}
