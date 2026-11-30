import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';
import { LanguageToggle } from '@/components/LanguageToggle';

export default async function Landing() {
  const { t, locale } = await getDictionary();
  return (
    <main className="mx-auto flex min-h-dvh max-w-3xl flex-col justify-center gap-8 px-4 py-12">
      <div className="flex items-center justify-between">
        <span className="text-2xl font-bold">
          <span className="text-income-fill">◉</span> {t.appName}
        </span>
        <LanguageToggle locale={locale} />
      </div>
      <h1 className="text-3xl font-bold leading-tight md:text-5xl">{t.tagline}</h1>
      <ul className="space-y-3 text-fg2">
        {t.landing.points.map((p) => (
          <li key={p} className="flex gap-3">
            <span aria-hidden className="text-income">✓</span>
            <span>{p}</span>
          </li>
        ))}
      </ul>
      <div className="flex flex-col gap-3 sm:flex-row">
        <Link href="/signup" className="btn-primary">{t.landing.getStarted}</Link>
        <Link href="/login" className="btn-ghost">{t.landing.signIn}</Link>
      </div>
    </main>
  );
}
