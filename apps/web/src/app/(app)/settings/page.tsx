import type { Metadata } from 'next';
import { getDictionary, getTheme } from '@/lib/i18n/server';
import { getCurrencies, getProfile, getUser } from '@/lib/data';
import { setLanguage, setTheme } from '@/app/actions/preferences';
import { ReportingCurrencyForm } from './SettingsForms';

export const metadata: Metadata = { title: 'Settings' };

export default async function SettingsPage() {
  const [{ t, locale }, theme, user, { profile, settings }, currencies] = await Promise.all([
    getDictionary(), getTheme(), getUser(), getProfile(), getCurrencies(),
  ]);
  return (
    <div className="max-w-2xl space-y-6">
      <h1 className="text-2xl font-semibold">{t.settings.title}</h1>

      <section className="card space-y-1" aria-labelledby="profile">
        <h2 id="profile" className="text-lg font-semibold">{t.settings.profile}</h2>
        <p>{profile?.display_name || '—'}</p>
        <p className="text-sm text-fg2" dir="ltr">{user?.email}</p>
      </section>

      <section className="card space-y-4">
        <form action={setLanguage} className="flex flex-wrap items-end gap-3">
          <div>
            <label htmlFor="locale" className="label">{t.settings.language}</label>
            <select id="locale" name="locale" defaultValue={locale} className="input">
              <option value="en">English</option>
              <option value="ur">اردو</option>
            </select>
          </div>
          <button type="submit" className="btn-primary">{t.settings.save}</button>
        </form>

        <form action={setTheme} className="flex flex-wrap items-end gap-3">
          <div>
            <label htmlFor="theme" className="label">{t.settings.theme}</label>
            <select id="theme" name="theme" defaultValue={theme} className="input">
              {(['dark', 'light', 'system'] as const).map((k) => <option key={k} value={k}>{t.settings.themes[k]}</option>)}
            </select>
          </div>
          <button type="submit" className="btn-primary">{t.settings.save}</button>
        </form>

        <ReportingCurrencyForm t={t} currencies={[...currencies.keys()]} current={settings?.reporting_currency ?? 'PKR'} />
      </section>

      <p className="text-sm text-fg2">📱 {t.settings.install}</p>
    </div>
  );
}
