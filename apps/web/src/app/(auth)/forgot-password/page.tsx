import type { Metadata } from 'next';
import { getDictionary } from '@/lib/i18n/server';
import { ForgotForm } from '../AuthForms';

export const metadata: Metadata = { title: 'Forgot password' };

export default async function ForgotPage() {
  const { t } = await getDictionary();
  return <ForgotForm t={t} />;
}
