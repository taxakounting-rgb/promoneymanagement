'use client';
import { useActionState } from 'react';
import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';
import { SubmitButton } from '@/components/SubmitButton';
import { FormMessage } from '@/components/FormMessage';
import { saveReportingCurrency } from './actions';

export function ReportingCurrencyForm({ t, currencies, current }: { t: Dictionary; currencies: string[]; current: string }) {
  const [state, action] = useActionState<FormState, FormData>(saveReportingCurrency, null);
  return (
    <form action={action} className="flex flex-wrap items-end gap-3">
      <div>
        <label htmlFor="reporting_currency" className="label">{t.settings.reportingCurrency}</label>
        <select id="reporting_currency" name="reporting_currency" defaultValue={current} className="input">
          {currencies.map((c) => <option key={c} value={c}>{c}</option>)}
        </select>
      </div>
      <SubmitButton className="btn-primary">{t.settings.save}</SubmitButton>
      <div className="w-full"><FormMessage state={state} t={t} successText={t.settings.saved} /></div>
    </form>
  );
}
