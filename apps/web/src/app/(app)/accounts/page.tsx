import type { Metadata } from 'next';
import { getDictionary } from '@/lib/i18n/server';
import { getAccounts, getCurrencies, getProfile, todayIn } from '@/lib/data';
import { fallbackMeta } from '@/lib/money/format';
import { Money } from '@/components/Money';
import { ConfirmButton } from '@/components/ConfirmButton';
import { AddAccountForm } from './AddAccountForm';
import { archiveAccount } from './actions';

export const metadata: Metadata = { title: 'Accounts' };

export default async function AccountsPage() {
  const { t } = await getDictionary();
  const [accounts, currencies, { profile }] = await Promise.all([getAccounts(), getCurrencies(), getProfile()]);
  const meta = (c: string) => currencies.get(c) ?? fallbackMeta(c);
  return (
    <div className="space-y-6">
      <h1 className="text-2xl font-semibold">{t.accounts.title}</h1>
      <section className="card">
        {accounts.length === 0 ? (
          <p className="text-fg2">{t.accounts.empty}</p>
        ) : (
          <ul className="divide-y divide-line">
            {accounts.map((a) => (
              <li key={a.account_id} className="flex flex-wrap items-center justify-between gap-3 py-3">
                <div>
                  <p className="font-medium">{a.name}</p>
                  <p className="text-xs text-muted">{t.accounts.types[a.type as keyof typeof t.accounts.types]} · {a.currency_code}</p>
                </div>
                <div className="flex items-center gap-3">
                  <Money value={a.balance} meta={meta(a.currency_code)} className="text-lg font-semibold" />
                  <form action={archiveAccount}>
                    <input type="hidden" name="id" value={a.account_id} />
                    <ConfirmButton message={`${t.accounts.archive}: ${a.name}?`} label={`${t.accounts.archive}: ${a.name}`} className="btn-ghost px-3 text-sm">{t.accounts.archive}</ConfirmButton>
                  </form>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>
      <section className="card" aria-labelledby="add-acc">
        <h2 id="add-acc" className="mb-4 text-lg font-semibold">{t.accounts.add}</h2>
        <AddAccountForm t={t} currencies={[...currencies.keys()]} defaultCurrency={profile?.default_currency ?? 'PKR'} today={todayIn()} />
      </section>
    </div>
  );
}
