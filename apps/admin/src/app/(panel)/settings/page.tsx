import { rpc, whoami, type AppVersion, type Setting } from '@/lib/admin';
import { can, dateTime, errorText } from '@/lib/format';
import { saveAppVersion, saveSetting } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { ErrorBox, Field, PageHead, Section } from '@/components/ui';

export const metadata = { title: 'App settings - ProMoney Admin' };

const NAMES: Record<string, string> = {
  maintenance_mode: 'Maintenance mode', maintenance_message: 'Maintenance message',
  signups_open: 'New sign-ups allowed', support_email: 'Support email',
};

function SettingRow({ s, editable }: { s: Setting; editable: boolean }) {
  const type = typeof s.value === 'boolean' ? 'boolean' : typeof s.value === 'number' ? 'number' : 'string';
  const id = `set-${s.key}`;
  const long = s.key.endsWith('_message');
  return (
    <div className="space-y-2 border-b border-line/60 pb-4 last:border-0 last:pb-0">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <p className="font-medium text-fg">{NAMES[s.key] ?? s.key}</p>
        <p className="text-xs text-muted">Changed {dateTime(s.updated_at)}{s.is_public ? ' - visible to the app' : ''}</p>
      </div>
      <p className="muted">{s.description}</p>
      {editable ? (
        <ActionForm action={saveSetting} submit="Save" tone="ghost" inline
                    confirm={s.key === 'maintenance_mode' && s.value === false ? 'Turn maintenance mode on? Users will only see the maintenance message.' : undefined}>
          <input type="hidden" name="key" value={s.key} /><input type="hidden" name="type" value={type} />
          {type === 'boolean' ? (
            <label className="flex min-h-[40px] items-center gap-2 text-sm text-fg2">
              <input id={id} type="checkbox" name="value" defaultChecked={s.value === true} className="h-4 w-4" /> On
            </label>
          ) : long ? (
            <textarea id={id} name="value" aria-label={NAMES[s.key] ?? s.key} defaultValue={String(s.value ?? '')} rows={2} maxLength={500} className="input min-w-[260px] flex-1 py-2" />
          ) : (
            <input id={id} name="value" aria-label={NAMES[s.key] ?? s.key} defaultValue={String(s.value ?? '')}
                   inputMode={type === 'number' ? 'numeric' : undefined} className="input min-w-[220px] flex-1" />
          )}
        </ActionForm>
      ) : <p className="text-sm text-fg2">{String(s.value) || '-'}</p>}
    </div>
  );
}

export default async function SettingsPage() {
  const meP = whoami();   // starts now, alongside the page data
  let settings: Setting[], versions: AppVersion[];
  try {
    [settings, versions] = await Promise.all([rpc<Setting[]>('admin_get_config'), rpc<AppVersion[]>('admin_list_app_versions')]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isAdmin = can(me.role, 'admin');
  return (
    <>
      <PageHead title="App settings" sub="These settings apply to the Android app only; the iOS and web apps are not affected. Changes reach the app the next time it opens or refreshes." />
      <Section title="App switches">
        {settings.map((s) => <SettingRow key={s.key} s={s} editable={isAdmin} />)}
      </Section>
      <Section title="App versions" sub="Phones older than the minimum version must update before using the app. Phones older than the latest version see an optional update prompt.">
        {versions.length === 0 && <p className="muted">No platforms set up.</p>}
        {versions.map((v) => (
          <div key={v.platform} className="space-y-2 border-b border-line/60 pb-4 last:border-0 last:pb-0">
            <p className="font-medium capitalize text-fg">{v.platform} <span className="text-xs font-normal text-muted">changed {dateTime(v.updated_at)}</span></p>
            {isAdmin ? (
              <ActionForm action={saveAppVersion} submit="Save version rules" tone="ghost">
                <input type="hidden" name="platform" value={v.platform} />
                <div className="grid gap-3 sm:grid-cols-2">
                  <Field label="Minimum version" htmlFor={`min-${v.platform}`}><input id={`min-${v.platform}`} name="min" defaultValue={v.min_supported_version} required pattern="[0-9]+(\.[0-9]+){0,3}" className="input num" /></Field>
                  <Field label="Latest version" htmlFor={`lat-${v.platform}`}><input id={`lat-${v.platform}`} name="latest" defaultValue={v.latest_version} required pattern="[0-9]+(\.[0-9]+){0,3}" className="input num" /></Field>
                  <Field label="Update message" htmlFor={`msg-${v.platform}`}><input id={`msg-${v.platform}`} name="message" defaultValue={v.update_message ?? ''} maxLength={300} className="input" /></Field>
                  <Field label="Store link" htmlFor={`url-${v.platform}`}><input id={`url-${v.platform}`} name="store_url" type="url" defaultValue={v.store_url ?? ''} className="input" /></Field>
                </div>
              </ActionForm>
            ) : <p className="text-sm text-fg2">Minimum {v.min_supported_version}, latest {v.latest_version}</p>}
          </div>
        ))}
      </Section>
    </>
  );
}
