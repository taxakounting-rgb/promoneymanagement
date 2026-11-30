import type { Metadata } from 'next';
import { getDictionary } from '@/lib/i18n/server';
import { LoginForm } from '../AuthForms';

export const metadata: Metadata = { title: 'Sign in' };

export default async function LoginPage({ searchParams }: { searchParams: Promise<{ next?: string; error?: string }> }) {
  const { t } = await getDictionary();
  const sp = await searchParams;
  const next = sp.next?.startsWith('/') && !sp.next.startsWith('//') ? sp.next : '/dashboard';
  return (
    <>
      {sp.error === 'callback' && <p role="alert" className="error-text mb-4">{t.auth.callbackError}</p>}
      <LoginForm t={t} next={next} />
    </>
  );
}
