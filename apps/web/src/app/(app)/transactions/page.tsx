import type { Metadata } from 'next';
import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';
import { getAccounts, getCashFlow, getCategories, getCurrencies, getTransactions, monthRange, todayIn } from '@/lib/data';
import { fallbackMeta } from '@/lib/money/format';
import { Money } from '@/components/Money';
import { TxnRow } from '@/components/TxnRow';
import { ConfirmButton } from '@/components/ConfirmButton';
import { TxnForms } from './TxnForms';
import { deleteTransaction } from './actions';

export const metadata: Metadata = { title: 'Transactions' };

export default async function TransactionsPage({ searchParams }: { searchParams: Promise<{ month?: string }> }) {
  const { t, locale } = await getDictionary();
  const today = todayIn();
  const sp = await searchParams;
  const month = sp.month && /^\d{4}-(0[1-9]|1[0-2])$/.test(sp.month) ? sp.month : today.slice(0, 7);
  const { from, to } = monthRange(month);
  const [accounts, categories, currencies, txns, totals] = await Promise.all([
    getAccounts(), getCategories(locale), getCurrencies(), getTransactions(from, to), getCashFlow(from, to),
  ]);
  const meta = (c: string) => currencies.get(c) ?? fallbackMeta(c);
  const accById = new Map(accounts.map((a) => [a.account_id, a]));
  const catById = new Map(categories.map((c) => [c.id, c.label]));

  return (
    <div className="space-y-6">
      <h1 className="text-2xl font-semibold">{t.txn.title}</h1>

      <section className="card" aria-labelledby="add-txn">
        <h2 id="add-txn" className="sr-only">{t.txn.add}</h2>
        {accounts.length === 0 ? (
          <p className="text-fg2">{t.txn.needAccount} <Link href="/accounts" className="text-info underline">{t.accounts.add}</Link></p>
        ) : (
          <TxnForms t={t} today={today}
            accounts={accounts.map((a) => ({ id: a.account_id, name: a.name, type: a.type, currency: a.currency_code }))}
            categories={categories.map((c) => ({ id: c.id, label: c.label, kind: c.kind }))} />
        )}
      </section>

      <section className="card" aria-labelledby="list">
        <form className="mb-4 flex flex-wrap items-end gap-3" method="get">
          <div>
            <label htmlFor="month" className="label">{t.txn.month}</label>
            <input id="month" name="month" type="month" defaultValue={month} className="input" />
          </div>
          <button type="submit" className="btn-ghost">↻</button>
        </form>
        <h2 id="list" className="sr-only">{t.txn.title}</h2>
        {totals.length > 0 && (
          <div className="mb-3 rounded-control bg-surface2 p-3 text-sm">
            <p className="mb-1 text-fg2">{t.txn.totals}</p>
            {totals.map((r) => (
              <p key={r.currency_code} className="flex flex-wrap gap-x-4">
                <span>{t.dashboard.income}: <Money value={r.income} meta={meta(r.currency_code)} tone="income" /></span>
                <span>{t.dashboard.expenses}: <Money value={r.net_expenses} meta={meta(r.currency_code)} tone="expense" /></span>
                <span>{t.dashboard.netCashFlow}: <Money value={r.net_cash_flow} meta={meta(r.currency_code)} signed /></span>
              </p>
            ))}
            <p className="mt-1 text-xs text-muted">{t.dashboard.transfersExcluded}</p>
          </div>
        )}
        {txns.length === 0 ? (
          <p className="text-fg2">{t.txn.empty}</p>
        ) : (
          <ul className="divide-y divide-line">
            {txns.map((x) => {
              const acc = accById.get(x.account_id);
              return (
                <TxnRow key={x.id} txn={x} t={t} accountName={acc?.name ?? ''}
                  categoryLabel={x.category_id ? catById.get(x.category_id) : undefined}
                  meta={meta(acc?.currency_code ?? x.currency_code)}
                  actions={
                    <form action={deleteTransaction}>
                      <input type="hidden" name="id" value={x.id} />
                      <ConfirmButton message={t.txn.confirmDelete} label={`${t.txn.delete}: ${x.description ?? x.txn_date}`}>✕</ConfirmButton>
                    </form>
                  } />
              );
            })}
          </ul>
        )}
      </section>
    </div>
  );
}
