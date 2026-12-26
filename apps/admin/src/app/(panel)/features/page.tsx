import { Fragment } from 'react';
import { rpc, whoami, type Feature, type FeatureUsage, type Plan } from '@/lib/admin';
import { can, errorText } from '@/lib/format';
import { setFeatureGlobal, setPlanFeature } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { ErrorBox, PageHead } from '@/components/ui';

export const metadata = { title: 'Features - ProMoney Admin' };

export default async function FeaturesPage() {
  const meP = whoami();   // starts now, alongside the page data
  let plans: Plan[], features: Feature[], usage: FeatureUsage[];
  try {
    [plans, features, usage] = await Promise.all([
      rpc<Plan[]>('admin_list_plans'), rpc<Feature[]>('admin_list_features'), rpc<FeatureUsage[]>('admin_feature_usage'),
    ]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isAdmin = can(me.role, 'admin');
  const cats = [...new Set(features.map((f) => f.category))];
  const use = new Map(usage.map((x) => [x.key, x]));
  const off = features.filter((f) => !f.enabled_globally).length;

  return (
    <>
      <PageHead title="Features"
                sub="Switch a feature off for everyone, or choose which plans include it. A per-user override (on the user page) wins over both." />
      <div className="card space-y-1 text-sm text-fg2">
        <p><span className="badge-good">Server</span> The database refuses new entries from the Android app (0.9.2 or later) for this feature while it is off. The iOS and web apps are not affected.
          Existing entries stay and can still be opened, edited and deleted.</p>
        <p><span className="badge-muted">App</span> A screen or tool inside the app (reports, exports, receipt scan). App 0.9.1 or later hides it; older apps keep showing it.</p>
        {off > 0 && <p className="text-warn">{off} feature{off === 1 ? ' is' : 's are'} off for everyone right now.</p>}
      </div>
      <div className="card overflow-x-auto p-0 md:p-0">
        <table className="table min-w-[760px]">
          <thead>
            <tr>
              <th>Feature</th>
              <th>Everyone</th>
              {plans.map((p) => <th key={p.id} className="text-center">{p.name}</th>)}
            </tr>
          </thead>
          <tbody>
            {cats.map((c) => (
              <Fragment key={c}>
                <tr><td colSpan={plans.length + 2} className="bg-surface2/60 text-xs font-semibold uppercase tracking-wide text-muted">{c}</td></tr>
                {features.filter((f) => f.category === c).map((f) => (
                  <tr key={f.key}>
                    <td>
                      <span className="text-fg">{f.name}</span>
                      {f.description && <p className="text-xs text-muted">{f.description}</p>}
                      <p className="mt-1 flex flex-wrap items-center gap-2 text-xs text-muted">
                        {use.get(f.key)?.enforced_by_server ? <span className="badge-good">Server</span> : <span className="badge-muted">App</span>}
                        {use.get(f.key)?.users_with_data != null && <span>{use.get(f.key)!.users_with_data} users have data</span>}
                        {(use.get(f.key)?.overrides_on ?? 0) > 0 && <span className="text-good">{use.get(f.key)!.overrides_on} forced on</span>}
                        {(use.get(f.key)?.overrides_off ?? 0) > 0 && <span className="text-warn">{use.get(f.key)!.overrides_off} forced off</span>}
                      </p>
                    </td>
                    <td>
                      {isAdmin ? (
                        <ActionForm action={setFeatureGlobal} submit={f.enabled_globally ? 'On' : 'Off'} tone={f.enabled_globally ? 'primary' : 'danger'} compact
                                    confirm={f.enabled_globally ? `Switch ${f.name} off for every user? New ${f.name} entries will be refused until you switch it back on.` : undefined}>
                          <input type="hidden" name="key" value={f.key} />
                          <input type="hidden" name="enabled" value={String(!f.enabled_globally)} />
                        </ActionForm>
                      ) : f.enabled_globally ? <span className="badge-good">On</span> : <span className="badge-bad">Off</span>}
                    </td>
                    {plans.map((p) => {
                      const on = p.features[f.key] ?? true;
                      return (
                        <td key={p.id} className={`text-center ${f.enabled_globally ? '' : 'opacity-40'}`}>
                          {isAdmin ? (
                            <ActionForm action={setPlanFeature} submit={on ? 'Included' : 'Not included'} tone={on ? 'ghost' : 'danger'} compact className="flex justify-center">
                              <input type="hidden" name="plan" value={p.id} />
                              <input type="hidden" name="key" value={f.key} />
                              <input type="hidden" name="enabled" value={String(!on)} />
                            </ActionForm>
                          ) : on ? <span className="badge-good">Included</span> : <span className="badge-muted">No</span>}
                        </td>
                      );
                    })}
                  </tr>
                ))}
              </Fragment>
            ))}
          </tbody>
        </table>
      </div>
      {isAdmin && <p className="muted">Click a button to flip it. Greyed columns mean the feature is off for everyone, so the plan setting has no effect.</p>}
    </>
  );
}
