'use client';
import Link from 'next/link';
import { useActionState } from 'react';
import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';
import { SubmitButton } from '@/components/SubmitButton';
import { FormMessage } from '@/components/FormMessage';
import { requestPasswordReset, signIn, signUp, updatePassword } from './actions';

export function LoginForm({ t, next }: { t: Dictionary; next: string }) {
  const [state, action] = useActionState<FormState, FormData>(signIn, null);
  return (
    <form action={action} className="space-y-4" noValidate>
      <h1 className="text-2xl font-semibold">{t.auth.signIn}</h1>
      <input type="hidden" name="next" value={next} />
      <div>
        <label htmlFor="email" className="label">{t.auth.email}</label>
        <input id="email" name="email" type="email" autoComplete="email" required className="input" />
      </div>
      <div>
        <label htmlFor="password" className="label">{t.auth.password}</label>
        <input id="password" name="password" type="password" autoComplete="current-password" required className="input" />
      </div>
      <FormMessage state={state} t={t} />
      <SubmitButton pendingLabel={t.common.loading}>{t.auth.signIn}</SubmitButton>
      <div className="flex flex-wrap justify-between gap-2 text-sm">
        <Link href="/forgot-password" className="text-info underline">{t.auth.forgot}</Link>
        <span className="text-fg2">{t.auth.noAccount} <Link href="/signup" className="text-info underline">{t.auth.signUp}</Link></span>
      </div>
    </form>
  );
}

export function SignupForm({ t }: { t: Dictionary }) {
  const [state, action] = useActionState<FormState, FormData>(signUp, null);
  if (state?.ok && state.message === 'checkEmail') {
    return <p role="status" className="text-warning">{t.auth.checkEmail}</p>;
  }
  return (
    <form action={action} className="space-y-4" noValidate>
      <div>
        <h1 className="text-2xl font-semibold">{t.auth.signUp}</h1>
        <p className="mt-1 text-sm text-fg2">{t.auth.signupNote}</p>
      </div>
      <div>
        <label htmlFor="display_name" className="label">{t.auth.name}</label>
        <input id="display_name" name="display_name" autoComplete="name" maxLength={100} required className="input" />
      </div>
      <div>
        <label htmlFor="email" className="label">{t.auth.email}</label>
        <input id="email" name="email" type="email" autoComplete="email" required className="input" />
      </div>
      <div>
        <label htmlFor="password" className="label">{t.auth.password}</label>
        <input id="password" name="password" type="password" autoComplete="new-password" minLength={8} required className="input" aria-describedby="pw-hint" />
        <p id="pw-hint" className="mt-1 text-sm text-muted">{t.auth.passwordHint}</p>
      </div>
      <FormMessage state={state} t={t} />
      <SubmitButton pendingLabel={t.common.loading}>{t.auth.signUp}</SubmitButton>
      <p className="text-sm text-fg2">{t.auth.haveAccount} <Link href="/login" className="text-info underline">{t.auth.signIn}</Link></p>
    </form>
  );
}

export function ForgotForm({ t }: { t: Dictionary }) {
  const [state, action] = useActionState<FormState, FormData>(requestPasswordReset, null);
  return (
    <form action={action} className="space-y-4" noValidate>
      <h1 className="text-2xl font-semibold">{t.auth.forgot}</h1>
      <div>
        <label htmlFor="email" className="label">{t.auth.email}</label>
        <input id="email" name="email" type="email" autoComplete="email" required className="input" />
      </div>
      <FormMessage state={state} t={t} successText={t.auth.resetSent} />
      <SubmitButton pendingLabel={t.common.loading}>{t.auth.sendReset}</SubmitButton>
      <Link href="/login" className="block text-sm text-info underline">{t.auth.signIn}</Link>
    </form>
  );
}

export function ResetForm({ t }: { t: Dictionary }) {
  const [state, action] = useActionState<FormState, FormData>(updatePassword, null);
  return (
    <form action={action} className="space-y-4" noValidate>
      <h1 className="text-2xl font-semibold">{t.auth.setPassword}</h1>
      <div>
        <label htmlFor="password" className="label">{t.auth.newPassword}</label>
        <input id="password" name="password" type="password" autoComplete="new-password" minLength={8} required className="input" />
        <p className="mt-1 text-sm text-muted">{t.auth.passwordHint}</p>
      </div>
      <FormMessage state={state} t={t} />
      <SubmitButton pendingLabel={t.common.loading}>{t.auth.setPassword}</SubmitButton>
    </form>
  );
}
