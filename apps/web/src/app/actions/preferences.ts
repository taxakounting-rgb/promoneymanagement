'use server';
import { cookies } from 'next/headers';
import { revalidatePath } from 'next/cache';
import { THEME_COOKIE, VERIFY_DISMISSED_COOKIE } from '@/lib/i18n/server';

const ONE_YEAR = 60 * 60 * 24 * 365;

export async function setTheme(formData: FormData) {
  const v = formData.get('theme');
  const theme = v === 'light' || v === 'system' ? v : 'dark';
  (await cookies()).set(THEME_COOKIE, theme, { path: '/', maxAge: ONE_YEAR, sameSite: 'lax' });
  revalidatePath('/', 'layout');
}

/** Hides the optional "verify your email" banner on this browser (verification is never required). */
export async function dismissVerifyBanner() {
  (await cookies()).set(VERIFY_DISMISSED_COOKIE, '1', { path: '/', maxAge: ONE_YEAR, sameSite: 'lax' });
  revalidatePath('/', 'layout');
}
