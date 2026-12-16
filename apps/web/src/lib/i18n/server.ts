import 'server-only';
import { cookies } from 'next/headers';
import { dictionaries, type Dictionary, type Locale } from './dictionaries';

export const THEME_COOKIE = 'pm_theme';

export const VERIFY_DISMISSED_COOKIE = 'pm_verify_dismissed';

/** v3 is English only; kept as a function so adding a locale later is local to this file. */
export async function getLocale(): Promise<Locale> {
  return 'en';
}

export async function getTheme(): Promise<'dark' | 'light' | 'system'> {
  const v = (await cookies()).get(THEME_COOKIE)?.value;
  return v === 'light' || v === 'system' ? v : 'dark';
}

export async function getDictionary(): Promise<{ locale: Locale; t: Dictionary }> {
  const locale = await getLocale();
  return { locale, t: dictionaries[locale] };
}
