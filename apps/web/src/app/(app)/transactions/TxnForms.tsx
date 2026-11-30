'use client';
import { useActionState, useEffect, useMemo, useRef, useState } from 'react';
import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';
import { SubmitButton } from '@/components/SubmitButton';
import { FormMessage } from '@/components/FormMessage';
import { addTransaction, addTransfer } from './actions';

type Acc = { id: string; name: string; type: string; currency: string };
type Cat = { id: string; label: string; kind: 'income' | 'expense' };

export function TxnForms({ t, accounts, categories, today }: { t: Dictionary; accounts: Acc[]; categories: Cat[]; today: string }) {
  const [tab, setTab] = useState<'expense' | 'income' | 'transfer'>('expense');
  const tabs = [
    { k: 'expense' as const, label: t.txn.expense },
    { k: 'income' as const, label: t.txn.income },
    { k: 'transfer' as const, label: t.txn.transfer },
  ];
  return (
    <div>
      <div role="tablist" aria-label={t.txn.add} className="mb-4 grid grid-cols-3 gap-1 rounded-control bg-surface2 p-1">
        {tabs.map((x) => (
          <button key={x.k} role="tab" type="button" aria-selected={tab === x.k} onClick={() => setTab(x.k)}
            className={`min-h-touch rounded-control text-sm font-medium ${tab === x.k ? 'bg-surface1 text-fg' : 'text-fg2'}`}>
            {x.label}
          </button>
        ))}
      </div>
      {tab === 'transfer'
        ? <TransferForm key="transfer" t={t} accounts={accounts} today={today} />
        : <IncomeExpenseForm key={tab} kind={tab} t={t} accounts={accounts} categories={categories.filter((c) => c.kind === tab)} today={today} />}
    </div>
  );
}

function useClientId(state: FormState) {
  // A fresh UUID per entry; re-submitting the same entry (retry) reuses it, so it can't be saved twice.
  const [id, setId] = useState(() => crypto.randomUUID());
  useEffect(() => { if (state?.ok) setId(crypto.randomUUID()); }, [state]);
  return id;
}

function IncomeExpenseForm({ kind, t, accounts, categories, today }: { kind: 'income' | 'expense'; t: Dictionary; accounts: Acc[]; categories: Cat[]; today: string }) {
  const [state, action] = useActionState<FormState, FormData>(addTransaction, null);
  const clientId = useClientId(state);
  const formRef = useRef<HTMLFormElement>(null);
  const [accountId, setAccountId] = useState(accounts[0]?.id ?? '');
  useEffect(() => { if (state?.ok) formRef.current?.querySelectorAll<HTMLInputElement>('input[name=amount],input[name=description]').forEach((i) => { i.value = ''; }); }, [state]);
  const currency = accounts.find((a) => a.id === accountId)?.currency ?? '';
  return (
    <form ref={formRef} action={action} className="grid gap-4 md:grid-cols-2" noValidate>
      <input type="hidden" name="kind" value={kind} />
      <input type="hidden" name="client_id" value={clientId} />
      <div>
        <label htmlFor={`${kind}-amount`} className="label">{t.txn.amount} <span className="text-muted">{currency}</span></label>
        <input id={`${kind}-amount`} name="amount" inputMode="decimal" required autoFocus className="input amount w-full text-lg" dir="ltr" placeholder="0" />
      </div>
      <div>
        <label htmlFor={`${kind}-account`} className="label">{t.txn.account}</label>
        <select id={`${kind}-account`} name="account_id" className="input" value={accountId} onChange={(e) => setAccountId(e.target.value)}>
          {accounts.map((a) => <option key={a.id} value={a.id}>{a.name} ({a.currency})</option>)}
        </select>
      </div>
      <div>
        <label htmlFor={`${kind}-category`} className="label">{t.txn.category}</label>
        <select id={`${kind}-category`} name="category_id" className="input" defaultValue="">
          <option value="">—</option>
          {categories.map((c) => <option key={c.id} value={c.id}>{c.label}</option>)}
        </select>
      </div>
      <div>
        <label htmlFor={`${kind}-date`} className="label">{t.txn.date}</label>
        <input id={`${kind}-date`} name="txn_date" type="date" defaultValue={today} required className="input" />
      </div>
      <div className="md:col-span-2">
        <label htmlFor={`${kind}-desc`} className="label">{t.txn.description}</label>
        <input id={`${kind}-desc`} name="description" maxLength={200} className="input" />
      </div>
      <div className="md:col-span-2">
        <FormMessage state={state} t={t} successText={t.txn.saved} />
        <div className="mt-2"><SubmitButton className="btn-primary" pendingLabel={t.common.loading}>{t.txn.save}</SubmitButton></div>
      </div>
    </form>
  );
}

function TransferForm({ t, accounts, today }: { t: Dictionary; accounts: Acc[]; today: string }) {
  const [state, action] = useActionState<FormState, FormData>(addTransfer, null);
  const clientId = useClientId(state);
  const [fromId, setFromId] = useState(accounts[0]?.id ?? '');
  const [toId, setToId] = useState(accounts[1]?.id ?? accounts[0]?.id ?? '');
  const from = useMemo(() => accounts.find((a) => a.id === fromId), [accounts, fromId]);
  const to = useMemo(() => accounts.find((a) => a.id === toId), [accounts, toId]);
  const crossCurrency = from && to && from.currency !== to.currency;
  return (
    <form action={action} className="grid gap-4 md:grid-cols-2" noValidate>
      <input type="hidden" name="client_id" value={clientId} />
      <div>
        <label htmlFor="tr-from" className="label">{t.txn.fromAccount}</label>
        <select id="tr-from" name="from_account_id" className="input" value={fromId} onChange={(e) => setFromId(e.target.value)}>
          {accounts.map((a) => <option key={a.id} value={a.id}>{a.name} ({a.currency})</option>)}
        </select>
      </div>
      <div>
        <label htmlFor="tr-to" className="label">{t.txn.toAccount}</label>
        <select id="tr-to" name="to_account_id" className="input" value={toId} onChange={(e) => setToId(e.target.value)}>
          {accounts.map((a) => <option key={a.id} value={a.id}>{a.name} ({a.currency})</option>)}
        </select>
      </div>
      <div>
        <label htmlFor="tr-amount" className="label">{t.txn.amount} <span className="text-muted">{from?.currency}</span></label>
        <input id="tr-amount" name="amount" inputMode="decimal" required className="input amount w-full text-lg" dir="ltr" placeholder="0" />
      </div>
      {crossCurrency && (
        <div>
          <label htmlFor="tr-to-amount" className="label">{t.txn.toAmount} <span className="text-muted">{to?.currency}</span></label>
          <input id="tr-to-amount" name="to_amount" inputMode="decimal" required className="input amount w-full text-lg" dir="ltr" placeholder="0" />
        </div>
      )}
      <div>
        <label htmlFor="tr-date" className="label">{t.txn.date}</label>
        <input id="tr-date" name="txn_date" type="date" defaultValue={today} required className="input" />
      </div>
      <div className="md:col-span-2">
        <label htmlFor="tr-desc" className="label">{t.txn.description}</label>
        <input id="tr-desc" name="description" maxLength={200} className="input" />
      </div>
      {to?.type === 'credit_card' && <p className="text-sm text-info md:col-span-2">ⓘ {t.txn.cardPaymentHint}</p>}
      <div className="md:col-span-2">
        <FormMessage state={state} t={t} successText={t.txn.saved} />
        <div className="mt-2"><SubmitButton className="btn-primary" pendingLabel={t.common.loading}>{t.txn.save}</SubmitButton></div>
      </div>
    </form>
  );
}
