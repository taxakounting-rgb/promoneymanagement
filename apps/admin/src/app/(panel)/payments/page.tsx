import Link from 'next/link';
import { rpc, whoami, type Payment } from '@/lib/admin';
import { can, date, errorText, money } from '@/lib/format';
import { setPaymentStatus } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { Empty, ErrorBox, PageHead, Pager, StatusBadge, methodLabel } from '@/components/ui';

export const metadata = { title: 'Payments - ProMoney Admin' };
const LIMIT = 100;

export default async function PaymentsPage({ searchParams }: { searchParams: Promise<{ q?: string; offset?: string }> }) {
  const sp = await searchParams;
  const meP = whoami();   // starts now, alongside the page data
  const offset = Math.max(0, Number.parseInt(sp.offset ?? '0', 10) || 0);
  let data: { totals: { currency: string; amount: string }[]; rows: Payment[] };
  try {
    data = await rpc('admin_list_payments', { p_search: sp.q || null, p_limit: LIMIT, p_offset: offset });
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isAdmin = can(me.role, 'admin');
  // The function does not return a count, so "next" shows whenever a full page came back.
  const total = offset + data.rows.length + (data.rows.length === LIMIT ? 1 : 0);
  return (
    <>
      <PageHead title="Payments" sub="Payments recorded by admins (cash, bank transfer, JazzCash and others). To record one, open the user.">
        <div className="text-right">
          <p className="label">Total paid, all time</p>
          {data.totals.length === 0 ? <p className="muted">None</p>
            : data.totals.map((t) => <p key={t.currency} className="num text-lg font-semibold">{money(t.amount, t.currency)}</p>)}
        </div>
      </PageHead>
      <form method="get" className="card flex flex-wrap items-end gap-3">
        <div className="min-w-[220px] flex-1">
          <label className="label" htmlFor="q">Search</label>
          <input id="q" name="q" defaultValue={sp.q ?? ''} className="input" placeholder="Email or reference" />
        </div>
        <button className="btn-primary" type="submit">Search</button>
        {sp.q && <Link href="/payments" className="btn-ghost">Clear</Link>}
        {isAdmin && (
          <a className="btn-ghost ml-auto" href={`/export/payments${sp.q ? `?q=${encodeURIComponent(sp.q)}` : ''}`} download>
            Download CSV
          </a>
        )}
        <Link className="btn-ghost" href="/revenue">Revenue report</Link>
      </form>
      <div className="card overflow-x-auto p-0 md:p-0">
        {data.rows.length === 0 ? <div className="p-4"><Empty>No payments.</Empty></div> : (
          <table className="table min-w-[900px]">
            <thead><tr><th>Date</th><th>User</th><th>Amount</th><th>Method</th><th>Plan / period</th><th>Status</th></tr></thead>
            <tbody>
              {data.rows.map((p) => (
                <tr key={p.id}>
                  <td className="num">{date(p.paid_at)}</td>
                  <td>{p.user_id ? <Link className="text-fg hover:underline" href={`/users/${p.user_id}`}>{p.email}</Link> : <span className="text-muted">Deleted user</span>}
                    {p.note && <p className="text-xs text-muted">{p.note}</p>}</td>
                  <td className="num font-medium text-fg">{money(p.amount, p.currency)}</td>
                  <td>{methodLabel(p.method)}{p.reference && <p className="text-xs text-muted">{p.reference}</p>}</td>
                  <td>{p.plan ?? '-'}{p.period_end && <p className="text-xs text-muted">{date(p.period_start)} - {date(p.period_end)}</p>}</td>
                  <td>
                    {isAdmin ? (
                      <ActionForm action={setPaymentStatus} submit="Save" tone="ghost" inline compact>
                        <input type="hidden" name="id" value={p.id} />
                        <select name="status" defaultValue={p.status} aria-label="Payment status" className="input w-auto">
                          {['paid', 'pending', 'failed', 'refunded'].map((x) => <option key={x}>{x}</option>)}
                        </select>
                      </ActionForm>
                    ) : <StatusBadge status={p.status} />}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <Pager base="/payments" params={{ q: sp.q }} offset={offset} limit={LIMIT} total={total} />
    </>
  );
}
