'use server';
import { cookies } from 'next/headers';
import { revalidatePath } from 'next/cache';
import { createClient } from '@/lib/supabase/server';
import { LOCALE_COOKIE, THEME_COOKIE } from '@/lib/i18n/server';

const ONE_YEAR = 60 * 60 * 24 * 365;

export async function setLanguage(formData: FormData) {
  const locale = formData.get('locale') === 'ur' ? 'ur' : 'en';
  (await cookies()).set(LOCALE_COOKIE, locale, { path: '/', maxAge: ONE_YEAR, sameSite: 'lax' });
  // Keep the profile in sync when signed in (best effort).
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (user) {
    const { data: p } = await supabase.from('profiles').select('version').eq('id', user.id).maybeSingle();
    if (p) await supabase.from('profiles').update({ language: locale, version: p.version }).eq('id', user.id);
  }
  revalidatePath('/', 'layout');
}

export async function setTheme(formData: FormData) {
  const v = formData.get('theme');
  const theme = v === 'light' || v === 'system' ? v : 'dark';
  (await cookies()).set(THEME_COOKIE, theme, { path: '/', maxAge: ONE_YEAR, sameSite: 'lax' });
  revalidatePath('/', 'layout');
}
