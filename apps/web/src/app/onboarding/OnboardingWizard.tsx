'use client';
import Link from 'next/link';
import { useActionState, useState } from 'react';
import { fmt, type Dictionary } from '@/lib/i18n/dictionaries';
import { ONBOARDING_ACCOUNT_TYPES, parseAmount, parseAmountOrZero, type OnboardingAccountType } from '@/lib/validation';
import type { ErrorKey } from '@/lib/errors';
import { SubmitButton } from '@/components/SubmitButton';
import { completeOnboarding, type OnboardingState } from './actions';

type Currency = { code: string; minorUnits: number };
const TOTAL = 4;

/**
 * 4-step wizard: 1 currency → 2 first account → 3 monthly budget (skippable) → 4 done.
 * Steps 1–3 are held in memory; step 3 submits everything in one atomic server call.
 */
export function OnboardingWizard({ t, currencies, initialCurrency, name }: {
  t: Dictionary; currencies: Currency[]; initialCurrency: string; name: string;
}) {
  const o = t.onboarding;
  const [step, setStep] = useState(1);
  const [currency, setCurrency] = useState(initialCurrency);
  const [accountType, setAccountType] = useState<OnboardingAccountType>('cash');
  const [accountName, setAccountName] = useState<string>(o.defaultAccountName.cash);
  const [nameTouched, setNameTouched] = useState(false);
  const [balance, setBalance] = useState('');
  const [budget, setBudget] = useState('');
  const [localError, setLocalError] = useState<ErrorKey | null>(null);
  const [state, action] = useActionState<OnboardingState, FormData>(completeOnboarding, null);

  const minor = currencies.find((c) => c.code === currency)?.minorUnits ?? 2;
  const shownStep = state?.ok ? 4 : step;
  const error = localError ?? (state && !state.ok ? state.error : null);

  function nextFromAccount() {
    const n = accountName.trim();
    if (n.length < 1 || n.length > 80) return setLocalError('invalid_account_name');
    const b = parseAmountOrZero(balance, minor);
    if (!b.ok) return setLocalError(b.error);
    setLocalError(null);
    setStep(3);
  }

  return (
    <section className="card space-y-6" aria-labelledby="ob-title">
      <header className="space-y-3">
        <p className="text-sm text-fg2">{fmt(o.stepOf, { n: shownStep, total: TOTAL })}</p>
        <ol className="grid grid-cols-4 gap-2" aria-label={o.title}>
          {o.steps.map((label, i) => (
            <li key={label} aria-current={i + 1 === shownStep ? 'step' : undefined}>
              <span className={`block h-1.5 rounded-full ${i + 1 <= shownStep ? 'bg-brand' : 'bg-surface2'}`} />
              <span className="mt-1 block text-xs text-fg2">{label}</span>
            </li>
          ))}
        </ol>
      </header>

      {shownStep === 1 && (
        <div className="space-y-4">
          <h1 id="ob-title" className="text-2xl font-semibold">{name ? fmt(o.welcome, { name: name.split(' ')[0] ?? name }) : o.title}</h1>
          <h2 className="text-lg font-semibold">{o.currencyTitle}</h2>
          <p className="text-sm text-fg2">{o.currencyBody}</p>
          <div>
            <label htmlFor="ob-currency" className="label">{t.accounts.currency}</label>
            <select id="ob-currency" className="input" value={currency} onChange={(e) => setCurrency(e.target.value)}>
              {currencies.map((c) => <option key={c.code} value={c.code}>{c.code}</option>)}
            </select>
          </div>
          <button type="button" className="btn-primary w-full" onClick={() => setStep(2)}>{o.next}</button>
        </div>
      )}

      {shownStep === 2 && (
        <div className="space-y-4">
          <h1 id="ob-title" className="text-2xl font-semibold">{o.accountTitle}</h1>
          <p className="text-sm text-fg2">{o.accountBody}</p>
          <fieldset>
            <legend className="label">{o.accountType}</legend>
            <div className="grid grid-cols-2 gap-2">
              {ONBOARDING_ACCOUNT_TYPES.map((k) => (
                <label key={k} className={`btn border ${accountType === k ? 'border-brand bg-surface2' : 'border-control'} cursor-pointer text-sm`}>
                  <input type="radio" name="ob-type" value={k} className="sr-only" checked={accountType === k}
                    onChange={() => { setAccountType(k); if (!nameTouched) setAccountName(o.defaultAccountName[k]); }} />
                  {t.accounts.types[k]}
                </label>
              ))}
            </div>
          </fieldset>
          <div>
            <label htmlFor="ob-name" className="label">{o.accountName}</label>
            <input id="ob-name" className="input" maxLength={80} value={accountName}
              onChange={(e) => { setAccountName(e.target.value); setNameTouched(true); }} />
          </div>
          <div>
            <label htmlFor="ob-balance" className="label">{o.balance} ({currency})</label>
            <input id="ob-balance" className="input amount w-full" inputMode="decimal" placeholder="0" value={balance}
              onChange={(e) => { setBalance(e.target.value); setLocalError(null); }} aria-invalid={!!localError} />
          </div>
          {error && <p role="alert" className="error-text">{t.errors[error]}</p>}
          <div className="flex gap-3">
            <button type="button" className="btn-ghost flex-1" onClick={() => { setLocalError(null); setStep(1); }}>{o.back}</button>
            <button type="button" className="btn-primary flex-1" onClick={nextFromAccount}>{o.next}</button>
          </div>
        </div>
      )}

      {shownStep === 3 && (
        <form action={action} className="space-y-4" noValidate
          onSubmit={(e) => {
            const skip = (e.nativeEvent as SubmitEvent).submitter?.getAttribute('value') === '1';
            if (!skip && budget.trim() !== '') {
              const b = parseAmount(budget, minor);
              if (!b.ok) { e.preventDefault(); setLocalError(b.error); return; }
            }
            setLocalError(null);
          }}>
          <h1 id="ob-title" className="text-2xl font-semibold">{o.budgetTitle}</h1>
          <p className="text-sm text-fg2">{o.budgetBody}</p>
          <input type="hidden" name="currency" value={currency} />
          <input type="hidden" name="account_type" value={accountType} />
          <input type="hidden" name="account_name" value={accountName} />
          <input type="hidden" name="balance" value={balance} />
          <div>
            <label htmlFor="ob-budget" className="label">{o.budgetAmount} ({currency})</label>
            <input id="ob-budget" name="budget" className="input amount w-full" inputMode="decimal" placeholder="0"
              value={budget} onChange={(e) => { setBudget(e.target.value); setLocalError(null); }} />
          </div>
          {error && <p role="alert" className="error-text">{t.errors[error]}</p>}
          <div className="flex flex-wrap gap-3">
            <button type="button" className="btn-ghost" onClick={() => { setLocalError(null); setStep(2); }}>{o.back}</button>
            <SubmitButton className="btn-ghost flex-1" name="skip_budget" value="1">{o.skip}</SubmitButton>
            <SubmitButton className="btn-primary flex-1" pendingLabel={t.common.loading}>{o.finish}</SubmitButton>
          </div>
        </form>
      )}

      {shownStep === 4 && state?.ok && (
        <div className="space-y-4" role="status">
          <h1 id="ob-title" className="text-2xl font-semibold">{o.doneTitle}</h1>
          <p className="text-fg2">{o.doneBody}</p>
          <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-2 text-sm">
            <dt className="text-fg2">{o.summaryCurrency}</dt><dd>{state.summary.currency}</dd>
            <dt className="text-fg2">{o.summaryAccount}</dt>
            <dd>{state.summary.accountName} · <span className="amount">{state.summary.balance} {state.summary.currency}</span></dd>
            <dt className="text-fg2">{o.summaryBudget}</dt>
            <dd>{state.summary.budget ? <span className="amount">{state.summary.budget} {state.summary.currency}</span> : o.noBudget}</dd>
          </dl>
          <Link href="/dashboard" className="btn-primary w-full">{o.goDashboard}</Link>
        </div>
      )}
    </section>
  );
}
