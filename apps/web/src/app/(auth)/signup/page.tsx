import type { Metadata } from 'next';
import { getDictionary } from '@/lib/i18n/server';
import { SignupForm } from '../AuthForms';

export const metadata: Metadata = { title: 'Create account' };

export default async function SignupPage() {
  const { t } = await getDictionary();
  return <SignupForm t={t} />;
}
