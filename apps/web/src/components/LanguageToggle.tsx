import { setLanguage } from '@/app/actions/preferences';
import type { Locale } from '@/lib/i18n/dictionaries';

/** Switches between English and Urdu (stored in a cookie; works signed in or out). */
export function LanguageToggle({ locale }: { locale: Locale }) {
  const next = locale === 'ur' ? 'en' : 'ur';
  return (
    <form action={setLanguage}>
      <input type="hidden" name="locale" value={next} />
      <button type="submit" className="btn-ghost min-h-touch px-3 text-sm" lang={next}>
        {next === 'ur' ? 'اردو' : 'English'}
      </button>
    </form>
  );
}
