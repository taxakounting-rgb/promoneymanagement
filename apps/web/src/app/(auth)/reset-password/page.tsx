import type { Metadata } from 'next';
import { redirect } from 'next/navigation';
import { getDictionary } from '@/lib/i18n/server';
import { getUser } from '@/lib/data';
import { ResetForm } from '../AuthForms';

export const metadata: Metadata = { title: 'Set new password' };

export default async function ResetPage() {
  // Reached through the emailed link, which signs the user in via /auth/callback.
  if (!(await getUser())) redirect('/login?error=callback');
  const { t } = await getDictionary();
  return <ResetForm t={t} />;
}
