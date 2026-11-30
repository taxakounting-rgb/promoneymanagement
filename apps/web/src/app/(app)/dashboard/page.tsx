import type { Metadata } from 'next';
import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';
import { getAccounts, getCards, getCashFlow, getCategories, getCurrencies, getNetWorth, getProfile, getRecentTransactions, monthRange, todayIn } from '@/lib/data';
import { fallbackMeta } from '@/lib/money/format';
import { Money } from '@/components/Money';
import { TxnRow } from '@/components/TxnRow';

export const metadata: Metadata = { title: 'Dashboard' };

export default async function Dashboard() {
  const { t, locale } = await getDictionary();
  const [{ profile, settings }, accounts, currencies] = await Promise.all([getProfile(), getAccounts(), getCurrencies()]);
  const meta = (c: string) => currencies.get(c) ?? fallbackMeta(c);

  if (accounts.length === 0) {
    return (
      <section className="card max-w-xl space-y-4">
        <h1 className="text-2xl font-semibold">{t.dashboard.emptyTitle}</h1>
        <p className="text-fg2">{t.dashboard.emptyBody}</p>
        <Link href="/accounts" className="btn-primary">{t.dashboard.addFirstAccount}</Link>
      </section>
    );
  }

  const reporting = settings?.reporting_currency ?? profile?.default_currency ?? 'PKR';
  const { from, to } = monthRange(todayIn().slice(0, 7));
  const [netWorth, cashFlow, cards, recent, categories] = await Promise.all([
    getNetWorth(reporting), getCashFlow(from, to), getCards(), getRecentTransactions(10), getCategories(locale),
  ]);
  const accountsById = new Map(accounts.map((a) => [a.account_id, a]));
  const catById = new Map(categories.map((c) => [c.id, c.label]));

  return (
    <div className="space-y-6">
      <h1 className="text-2xl font-semibold">{t.dashboard.greeting}{profile?.display_name ? ` · ${profile.display_name}` : ''}</h1>

      <div className="grid gap-4 md:grid-cols-2">
        <section className="card" aria-labelledby="nw">
          <h2 id="nw" className="text-sm uppercase tracking-wide text-fg2">{t.dashboard.netWorth}</h2>
          {netWorth && (
            <>
              <p className="mt-2 text-4xl font-bold"><Money value={netWorth.net_worth} meta={meta(reporting)} /></p>
              <dl className="mt-3 flex gap-6 text-sm">
                <div><dt className="text-fg2">{t.dashboard.assets}</dt><dd><Money value={netWorth.assets} meta={meta(reporting)} /></dd></div>
                <div><dt className="text-fg2">{t.dashboard.liabilities}</dt><dd><Money value={netWorth.liabilities} meta={meta(reporting)} /></dd></div>
              </dl>
              {netWorth.missing_rates && netWorth.missing_rates.length > 0 && (
                <p className="mt-3 text-sm text-warning">⚠ {t.dashboard.missingRates} {netWorth.missing_rates.join(', ')}</p>
              )}
              {netWorth.stale_rates && <p className="mt-1 text-sm text-warning">⚠ {t.dashboard.staleRates}</p>}
            </>
          )}
        </section>

        <section className="card" aria-labelledby="cf">
          <h2 id="cf" className="text-sm uppercase tracking-wide text-fg2">{t.dashboard.cashFlow}</h2>
          {cashFlow.length === 0 ? (
            <p className="mt-2 text-fg2">{t.dashboard.noTransactions}</p>
          ) : (
            cashFlow.map((r) => (
              <dl key={r.currency_code} className="mt-2 grid grid-cols-3 gap-2 text-sm">
                <div><dt className="text-fg2">{t.dashboard.income}</dt><dd><Money value={r.income} meta={meta(r.currency_code)} tone="income" /></dd></div>
                <div><dt className="text-fg2">{t.dashboard.expenses} <span className="text-muted">({t.dashboard.refundsNote})</span></dt><dd><Money value={r.net_expenses} meta={meta(r.currency_code)} tone="expense" /></dd></div>
                <div><dt className="text-fg2">{t.dashboard.netCashFlow}</dt><dd className="font-semibold"><Money value={r.net_cash_flow} meta={meta(r.currency_code)} signed /></dd></div>
              </dl>
            ))
          )}
          <p className="mt-3 text-xs text-muted">{t.dashboard.transfersExcluded}</p>
        </section>
      </div>

      <div className="grid gap-4 md:grid-cols-2">
        <section className="card" aria-labelledby="acc">
          <div className="flex items-center justify-between">
            <h2 id="acc" className="text-lg font-semibold">{t.dashboard.accounts}</h2>
            <Link href="/accounts" className="text-sm text-info underline">{t.dashboard.viewAll}</Link>
          </div>
          <ul className="mt-3 divide-y divide-line">
            {accounts.map((a) => (
              <li key={a.account_id} className="flex items-center justify-between py-2">
                <span>{a.name} <span className="text-xs text-muted">{t.accounts.types[a.type as keyof typeof t.accounts.types]}</span></span>
                <Money value={a.balance} meta={meta(a.currency_code)} />
              </li>
            ))}
          </ul>
        </section>

        {cards.length > 0 && (
          <section className="card" aria-labelledby="cards">
            <h2 id="cards" className="text-lg font-semibold">{t.dashboard.cards}</h2>
            <ul className="mt-3 space-y-3">
              {cards.map((c) => (
                <li key={c.card_id}>
                  <p>{c.bank_name}{c.last4 ? ` ••${c.last4}` : ''}</p>
                  <dl className="grid grid-cols-2 text-sm">
                    <div><dt className="text-fg2">{t.dashboard.owed}</dt><dd><Money value={c.outstanding} meta={meta(c.currency_code)} tone="expense" /></dd></div>
                    <div><dt className="text-fg2">{t.dashboard.available}</dt><dd><Money value={c.available_credit} meta={meta(c.currency_code)} /></dd></div>
                  </dl>
                </li>
              ))}
            </ul>
          </section>
        )}
      </div>

      <section className="card" aria-labelledby="recent">
        <div className="flex items-center justify-between">
          <h2 id="recent" className="text-lg font-semibold">{t.dashboard.recent}</h2>
          <Link href="/transactions" className="text-sm text-info underline">{t.dashboard.viewAll}</Link>
        </div>
        {recent.length === 0 ? (
          <p className="mt-3 text-fg2">{t.dashboard.noTransactions}</p>
        ) : (
          <ul className="mt-3 divide-y divide-line">
            {recent.map((x) => (
              <TxnRow key={x.id} txn={x} t={t} accountName={accountsById.get(x.account_id)?.name ?? ''}
                categoryLabel={x.category_id ? catById.get(x.category_id) : undefined}
                meta={meta(accountsById.get(x.account_id)?.currency_code ?? x.currency_code)} />
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
