import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';

export default async function AuthLayout({ children }: { children: React.ReactNode }) {
  const { t } = await getDictionary();
  return (
    <main className="mx-auto flex min-h-dvh max-w-md flex-col justify-center gap-6 px-4 py-10">
      <Link href="/" className="text-xl font-bold"><span className="text-brand">◉</span> {t.appName}</Link>
      <div className="card">{children}</div>
    </main>
  );
}
