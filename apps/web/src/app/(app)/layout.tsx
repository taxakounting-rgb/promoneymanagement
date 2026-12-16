import Link from 'next/link';
import { redirect } from 'next/navigation';
import { cookies } from 'next/headers';
import { getDictionary, VERIFY_DISMISSED_COOKIE } from '@/lib/i18n/server';
import { getProfile, getUser } from '@/lib/data';
import { VerifyEmailBanner } from '@/components/VerifyEmailBanner';
import { signOut } from '../(auth)/actions';
import { NavLinks } from '@/components/NavLinks';

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  const user = await getUser();
  if (!user) redirect('/login');
  const [{ t }, { profile }, jar] = await Promise.all([getDictionary(), getProfile(), cookies()]);
  // New users finish the 4-step wizard first (direct signup lands here via /onboarding).
  if (profile && !profile.onboarding_completed_at) redirect('/onboarding');
  const showVerify = !!profile && !profile.email_verified_at && jar.get(VERIFY_DISMISSED_COOKIE)?.value !== '1';
  const items = [
    { href: '/dashboard', label: t.nav.dashboard, icon: '▣' },
    { href: '/transactions', label: t.nav.transactions, icon: '≡' },
    { href: '/accounts', label: t.nav.accounts, icon: '▤' },
    { href: '/settings', label: t.nav.settings, icon: '⚙' },
  ];
  return (
    <div className="min-h-dvh md:flex">
      <aside className="hidden w-60 shrink-0 flex-col border-e border-line bg-surface1 p-4 md:flex">
        <Link href="/dashboard" className="mb-6 text-xl font-bold"><span className="text-brand">◉</span> {t.appName}</Link>
        <NavLinks items={items} variant="sidebar" />
        <form action={signOut} className="mt-auto">
          <button className="btn-ghost w-full" type="submit">{t.nav.signOut}</button>
        </form>
      </aside>
      <div className="flex-1 pb-24 md:pb-8">
        <header className="flex items-center justify-between border-b border-line px-4 py-3 md:hidden">
          <Link href="/dashboard" className="text-lg font-bold"><span className="text-brand">◉</span> {t.appName}</Link>
          <form action={signOut}><button className="btn-ghost px-3 text-sm" type="submit">{t.nav.signOut}</button></form>
        </header>
        {showVerify && <VerifyEmailBanner t={t} />}
        <main className="mx-auto max-w-6xl px-4 py-6 md:px-8">{children}</main>
      </div>
      <nav aria-label="Main" className="fixed inset-x-0 bottom-0 z-10 border-t border-line bg-surface1 pb-[env(safe-area-inset-bottom)] md:hidden">
        <NavLinks items={items} variant="bottom" />
      </nav>
    </div>
  );
}
