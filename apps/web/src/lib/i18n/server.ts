import 'server-only';
import { cookies } from 'next/headers';
import { dictionaries, type Dictionary, type Locale } from './dictionaries';

export const LOCALE_COOKIE = 'pm_locale';
export const THEME_COOKIE = 'pm_theme';

export async function getLocale(): Promise<Locale> {
  const v = (await cookies()).get(LOCALE_COOKIE)?.value;
  return v === 'ur' ? 'ur' : 'en';
}

export async function getTheme(): Promise<'dark' | 'light' | 'system'> {
  const v = (await cookies()).get(THEME_COOKIE)?.value;
  return v === 'light' || v === 'system' ? v : 'dark';
}

export async function getDictionary(): Promise<{ locale: Locale; t: Dictionary }> {
  const locale = await getLocale();
  return { locale, t: dictionaries[locale] };
}
