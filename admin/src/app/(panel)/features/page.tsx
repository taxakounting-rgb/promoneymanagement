import { Fragment } from 'react';
import { rpc, whoami, type Feature, type Plan } from '@/lib/admin';
import { can, errorText } from '@/lib/format';
import { setFeatureGlobal, setPlanFeature } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { ErrorBox, PageHead } from '@/components/ui';

export const metadata = { title: 'Features - ProMoney Admin' };

export default async function FeaturesPage() {
  const me = (await whoami())!;
  let plans: Plan[], features: Feature[];
  try {
    [plans, features] = await Promise.all([rpc<Plan[]>('admin_list_plans'), rpc<Feature[]>('admin_list_features')]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const isAdmin = can(me.role, 'admin');
  const cats = [...new Set(features.map((f) => f.category))];

  return (
    <>
      <PageHead title="Features"
                sub="Switch a feature off for everyone, or choose which plans include it. A per-user override (on the user page) wins over both. The app picks up changes the next time it refreshes." />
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
                      {f.overrides > 0 && <p className="text-xs text-warn">{f.overrides} user override{f.overrides === 1 ? '' : 's'}</p>}
                    </td>
                    <td>
                      {isAdmin ? (
                        <ActionForm action={setFeatureGlobal} submit={f.enabled_globally ? 'On' : 'Off'} tone={f.enabled_globally ? 'primary' : 'danger'} compact
                                    confirm={f.enabled_globally ? `Switch ${f.name} off for every user?` : undefined}>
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
