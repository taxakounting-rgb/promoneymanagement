import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';
import { LanguageToggle } from '@/components/LanguageToggle';

export default async function AuthLayout({ children }: { children: React.ReactNode }) {
  const { t, locale } = await getDictionary();
  return (
    <main className="mx-auto flex min-h-dvh max-w-md flex-col justify-center gap-6 px-4 py-10">
      <div className="flex items-center justify-between">
        <Link href="/" className="text-xl font-bold"><span className="text-income-fill">◉</span> {t.appName}</Link>
        <LanguageToggle locale={locale} />
      </div>
      <div className="card">{children}</div>
    </main>
  );
}
