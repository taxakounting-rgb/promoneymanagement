'use client';

import { startTransition, useActionState } from 'react';
import { viewFinancials, type FinResult } from '@/app/actions';

function group(v: string | null | undefined): string {
  if (v === null || v === undefined || v === '') return '-';
  const neg = v.startsWith('-');
  const [i = '0', f = ''] = (neg ? v.slice(1) : v).split('.');
  const frac = f.length === 0 ? '' : '.' + f.slice(0, 2).padEnd(2, '0');
  return (neg ? '-' : '') + i.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + frac;
}

function Table({ title, head, rows }: { title: string; head: string[]; rows: (string | null | undefined)[][] }) {
  return (
    <div className="space-y-2">
      <h3 className="text-sm font-semibold text-fg">{title} <span className="text-muted">({rows.length})</span></h3>
      {rows.length === 0 ? <p className="muted">None.</p> : (
        <div className="overflow-x-auto">
          <table className="table min-w-[560px]">
            <thead><tr>{head.map((h) => <th key={h}>{h}</th>)}</tr></thead>
            <tbody>{rows.map((r, i) => <tr key={i}>{r.map((c, j) => <td key={j}>{c || '-'}</td>)}</tr>)}</tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/** Shows the user's money data only after the admin writes a reason; the database logs every view. */
export function FinancialView({ uid }: { uid: string }) {
  const [state, run, pending] = useActionState(viewFinancials, {} as FinResult);
  const d = state.data;
  return (
    <div className="space-y-4">
      <form className="flex flex-wrap items-end gap-2"
            onSubmit={(e) => { e.preventDefault(); const fd = new FormData(e.currentTarget); startTransition(() => run(fd)); }}>
        <input type="hidden" name="uid" value={uid} />
        <div className="min-w-[240px] flex-1">
          <label className="label" htmlFor="fin-reason">Reason (saved in the activity log)</label>
          <input id="fin-reason" name="reason" required minLength={5} maxLength={200} className="input"
                 placeholder="For example: user asked for help with a wrong balance" />
        </div>
        <button className="btn-ghost" type="submit" disabled={pending}>{pending ? 'Loading...' : 'Show financial data'}</button>
      </form>
      {state.error && <p role="alert" className="text-sm text-bad">{state.error}</p>}
      {d && (
        <div className="space-y-5">
          <p role="status" className="text-sm text-warn">{state.ok}</p>
          <Table title="Accounts" head={['Name', 'Type', 'Balance', 'Archived']}
                 rows={d.accounts.map((a) => [a.name, a.type, `${a.currency} ${group(a.balance)}`, a.archived ? 'Yes' : 'No'])} />
          <Table title="Latest 100 transactions" head={['Date', 'Type', 'Amount', 'Account', 'Category', 'Description']}
                 rows={d.transactions.map((t) => [t.date, t.kind, `${t.currency} ${group(t.amount)}`, t.account, t.category, t.description])} />
          <Table title="Budgets" head={['Name', 'Period', 'Limit']}
                 rows={d.budgets.map((b) => [b.name, b.period, b.limit ? `${b.currency} ${group(b.limit)}` : '-'])} />
          <Table title="Debts and loans" head={['Person', 'Direction', 'Outstanding', 'Status']}
                 rows={d.debts.map((x) => [x.counterparty, x.direction, `${x.currency} ${group(x.outstanding)}`, x.status])} />
          <Table title="Bills" head={['Name', 'Type', 'Amount', 'Status']}
                 rows={d.bills.map((b) => [b.name, b.type, b.amount ? `${b.currency} ${group(b.amount)}` : '-', b.status])} />
          <Table title="Subscriptions" head={['Name', 'Amount', 'Status']}
                 rows={d.subscriptions.map((x) => [x.name, `${x.currency} ${group(x.amount)}`, x.status])} />
        </div>
      )}
    </div>
  );
}
