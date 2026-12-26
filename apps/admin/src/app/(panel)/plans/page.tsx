import { rpc, whoami, type Feature, type Plan } from '@/lib/admin';
import { can, errorText, money } from '@/lib/format';
import { savePlan, setDefaultPlan } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { ErrorBox, Field, PageHead, Section } from '@/components/ui';

export const metadata = { title: 'Plans - ProMoney Admin' };

const PERIODS = ['free', 'monthly', 'quarterly', 'yearly', 'lifetime'];

function PlanFields({ p }: { p?: Plan }) {
  const k = p?.id ?? 'new';
  return (
    <>
      {p && <input type="hidden" name="id" value={p.id} />}
      <div className="grid gap-3 sm:grid-cols-3">
        <Field label="Code" htmlFor={`code-${k}`} hint={p ? 'Fixed after creation' : 'Lowercase, for example gold'}>
          <input id={`code-${k}`} name="code" defaultValue={p?.code ?? ''} readOnly={!!p} required pattern="[a-z][a-z0-9_]{1,31}" className="input font-mono read-only:opacity-60" />
        </Field>
        <Field label="Name" htmlFor={`name-${k}`}><input id={`name-${k}`} name="name" defaultValue={p?.name ?? ''} required maxLength={60} className="input" /></Field>
        <Field label="Billing" htmlFor={`bp-${k}`}>
          <select id={`bp-${k}`} name="billing_period" defaultValue={p?.billing_period ?? 'monthly'} className="input">
            {PERIODS.map((x) => <option key={x} value={x}>{x}</option>)}
          </select>
        </Field>
        <Field label="Price" htmlFor={`price-${k}`}><input id={`price-${k}`} name="price" defaultValue={p?.price ?? '0'} inputMode="decimal" className="input num" /></Field>
        <Field label="Currency" htmlFor={`cur-${k}`}><input id={`cur-${k}`} name="currency" defaultValue={p?.currency ?? 'PKR'} maxLength={3} className="input uppercase" /></Field>
        <Field label="Trial days" htmlFor={`trial-${k}`}><input id={`trial-${k}`} name="trial_days" type="number" min={0} max={365} defaultValue={p?.trial_days ?? 0} className="input num" /></Field>
        <Field label="Order" htmlFor={`sort-${k}`}><input id={`sort-${k}`} name="sort_order" type="number" defaultValue={p?.sort_order ?? 10} className="input num" /></Field>
      </div>
      <Field label="Description" htmlFor={`desc-${k}`}>
        <textarea id={`desc-${k}`} name="description" defaultValue={p?.description ?? ''} maxLength={500} rows={2} className="input py-2" />
      </Field>
      <label className="flex items-center gap-2 text-sm text-fg2">
        <input type="checkbox" name="is_active" defaultChecked={p?.is_active ?? true} className="h-4 w-4" /> Active (can be given to users)
      </label>
    </>
  );
}

export default async function PlansPage() {
  const meP = whoami();   // starts now, alongside the page data
  let plans: Plan[], features: Feature[];
  try {
    [plans, features] = await Promise.all([rpc<Plan[]>('admin_list_plans'), rpc<Feature[]>('admin_list_features')]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isAdmin = can(me.role, 'admin');
  return (
    <>
      <PageHead title="Plans" sub="Users without an assigned plan, or whose plan ended, use the default plan. Choose which features each plan has on the Features page." />
      <div className="grid gap-5 xl:grid-cols-2">
        {plans.map((p) => {
          const off = features.filter((f) => p.features[f.key] === false).length;
          return (
            <Section key={p.id} title={p.name} sub={`${money(p.price, p.currency)} ${p.billing_period} - ${p.users} users on it now - ${features.length - off} of ${features.length} features on`}>
              <div className="flex flex-wrap gap-2">
                {p.is_default && <span className="badge-info">Default plan</span>}
                {!p.is_active && <span className="badge-muted">Inactive</span>}
              </div>
              {isAdmin ? (
                <>
                  <ActionForm action={savePlan} submit="Save plan"><PlanFields p={p} /></ActionForm>
                  {!p.is_default && p.is_active && (
                    <ActionForm action={setDefaultPlan} submit="Make this the default plan" tone="ghost"
                                confirm={`Make ${p.name} the default plan for everyone without a plan?`}>
                      <input type="hidden" name="id" value={p.id} />
                    </ActionForm>
                  )}
                </>
              ) : p.description && <p className="muted">{p.description}</p>}
            </Section>
          );
        })}
      </div>
      {isAdmin && (
        <Section title="New plan" sub="A new plan starts with every feature on.">
          <ActionForm action={savePlan} submit="Create plan"><PlanFields /></ActionForm>
        </Section>
      )}
    </>
  );
}
