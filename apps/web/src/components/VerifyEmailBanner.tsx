'use client';
import { useActionState } from 'react';
import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';
import { sendVerificationLink } from '@/app/(auth)/actions';
import { dismissVerifyBanner } from '@/app/actions/preferences';
import { SubmitButton } from './SubmitButton';

/** Optional, dismissible email-verification prompt. The app never blocks on it. */
export function VerifyEmailBanner({ t }: { t: Dictionary }) {
  const [state, send] = useActionState<FormState, FormData>(sendVerificationLink, null);
  return (
    <div role="region" aria-label={t.verify.send} className="border-b border-line bg-surface2 px-4 py-3 md:px-8">
      <div className="mx-auto flex max-w-6xl flex-wrap items-center gap-3 text-sm">
        <p className="flex-1">{state?.ok ? t.verify.sent : t.verify.banner}</p>
        {state && !state.ok && state.error && <p role="alert" className="text-expense">{t.errors[state.error]}</p>}
        {!state?.ok && (
          <form action={send}><SubmitButton className="btn-ghost text-sm" pendingLabel={t.common.loading}>{t.verify.send}</SubmitButton></form>
        )}
        <form action={dismissVerifyBanner}><button type="submit" className="btn-ghost text-sm">{t.verify.dismiss}</button></form>
      </div>
    </div>
  );
}
