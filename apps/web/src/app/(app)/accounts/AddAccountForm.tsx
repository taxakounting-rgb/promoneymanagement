'use client';
import { useActionState, useEffect, useRef, useState } from 'react';
import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';
import { SubmitButton } from '@/components/SubmitButton';
import { FormMessage } from '@/components/FormMessage';
import { addAccount } from './actions';

const LIABILITIES = new Set(['credit_card', 'loan', 'other_liability']);

export function AddAccountForm({ t, currencies, defaultCurrency, today }: { t: Dictionary; currencies: string[]; defaultCurrency: string; today: string }) {
  const [state, action] = useActionState<FormState, FormData>(addAccount, null);
  const [type, setType] = useState('bank_current');
  const formRef = useRef<HTMLFormElement>(null);
  useEffect(() => { if (state?.ok) { formRef.current?.reset(); setType('bank_current'); } }, [state]);
  const isLiability = LIABILITIES.has(type);
  return (
    <form ref={formRef} action={action} className="grid gap-4 md:grid-cols-2" noValidate>
      <div className="md:col-span-2">
        <label htmlFor="name" className="label">{t.accounts.name}</label>
        <input id="name" name="name" required maxLength={80} className="input" placeholder="HBL, Meezan, JazzCash…" />
      </div>
      <div>
        <label htmlFor="type" className="label">{t.accounts.type}</label>
        <select id="type" name="type" className="input" value={type} onChange={(e) => setType(e.target.value)}>
          {Object.entries(t.accounts.types).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
      </div>
      <div>
        <label htmlFor="currency" className="label">{t.accounts.currency}</label>
        <select id="currency" name="currency" defaultValue={defaultCurrency} className="input">
          {currencies.map((c) => <option key={c} value={c}>{c}</option>)}
        </select>
      </div>
      <div>
        <label htmlFor="opening_balance" className="label">{isLiability ? t.accounts.openingOwed : t.accounts.openingBalance}</label>
        <input id="opening_balance" name="opening_balance" inputMode="decimal" className="input amount w-full" placeholder="0" dir="ltr" aria-describedby={isLiability ? 'liab-hint' : undefined} />
        {isLiability && <p id="liab-hint" className="mt-1 text-xs text-muted">{t.accounts.liabilityHint}</p>}
      </div>
      <div>
        <label htmlFor="opening_date" className="label">{t.accounts.openingDate}</label>
        <input id="opening_date" name="opening_date" type="date" defaultValue={today} required className="input" />
      </div>
      {type === 'credit_card' && (
        <>
          <div>
            <label htmlFor="credit_limit" className="label">{t.accounts.creditLimit}</label>
            <input id="credit_limit" name="credit_limit" inputMode="decimal" required className="input amount w-full" dir="ltr" />
          </div>
          <div>
            <label htmlFor="statement_day" className="label">{t.accounts.statementDay}</label>
            <input id="statement_day" name="statement_day" type="number" min={1} max={31} defaultValue={20} required className="input" />
          </div>
        </>
      )}
      <div>
        <label htmlFor="last4" className="label">{t.accounts.last4}</label>
        <input id="last4" name="last4" inputMode="numeric" pattern="\d{4}" maxLength={4} className="input" dir="ltr" />
      </div>
      <div className="md:col-span-2">
        <FormMessage state={state} t={t} successText={t.accounts.saved} />
        <div className="mt-2"><SubmitButton className="btn-primary" pendingLabel={t.common.loading}>{t.accounts.add}</SubmitButton></div>
      </div>
    </form>
  );
}
