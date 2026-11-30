import Link from 'next/link';
import { getDictionary } from '@/lib/i18n/server';

export default async function NotFound() {
  const { t } = await getDictionary();
  return (
    <main className="mx-auto flex min-h-dvh max-w-md flex-col items-center justify-center gap-4 px-4 text-center">
      <h1 className="text-2xl font-semibold">{t.common.notFound}</h1>
      <Link href="/" className="btn-primary">{t.common.home}</Link>
    </main>
  );
}
