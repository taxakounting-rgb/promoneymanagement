import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { getDictionary } from '@/lib/i18n/server';
import { getCurrencies, getProfile, getUser } from '@/lib/data';
import { OnboardingWizard } from './OnboardingWizard';

export const metadata: Metadata = { title: 'Set up' };

// Shown first in the currency list; every other active ISO currency follows.
const PINNED = ['PKR', 'USD', 'AED', 'GBP', 'EUR', 'SAR', 'CAD', 'AUD', 'INR'];

export default async function OnboardingPage() {
  const user = await getUser();
  if (!user) redirect('/login?next=/onboarding');
  const [{ t }, { profile }, currencies] = await Promise.all([getDictionary(), getProfile(), getCurrencies()]);
  if (profile?.onboarding_completed_at) redirect('/dashboard');

  const codes = [...currencies.keys()];
  const ordered = [...PINNED.filter((c) => currencies.has(c)), ...codes.filter((c) => !PINNED.includes(c)).sort()];
  const list = ordered.map((code) => ({ code, minorUnits: currencies.get(code)!.minorUnits }));

  return (
    <main className="mx-auto flex min-h-dvh max-w-lg flex-col justify-center gap-6 px-4 py-10">
      <p className="text-xl font-bold"><span className="text-brand">◉</span> {t.appName}</p>
      <OnboardingWizard t={t} currencies={list} initialCurrency={(profile?.default_currency as string) ?? 'PKR'} name={(profile?.display_name as string) ?? ''} />
    </main>
  );
}
