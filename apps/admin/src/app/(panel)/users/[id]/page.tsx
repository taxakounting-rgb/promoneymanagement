import Link from 'next/link';
import { notFound } from 'next/navigation';
import { rpc, whoami, type AuditRow, type Feature, type Plan, type UserDetail } from '@/lib/admin';
import { can, date, dateTime, dayInput, errorText, isFuture, money } from '@/lib/format';
import {
  banUser, clearUserPlan, confirmEmail, deleteUser, recordPayment, renameUser, sendReset, setPassword, setUserFeature,
  setUserPlan, signOutUser, unbanUser,
} from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { FinancialView } from '@/components/FinancialView';
import { ErrorBox, Field, PAYMENT_METHODS, Section, StatusBadge, actionLabel, methodLabel } from '@/components/ui';

export const metadata = { title: 'User - ProMoney Admin' };

export default async function UserPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  if (!/^[0-9a-f-]{36}$/i.test(id)) notFound();
  const me = (await whoami())!;
  let u: UserDetail, plans: Plan[], features: Feature[], log: AuditRow[];
  try {
    [u, plans, features, log] = await Promise.all([
      rpc<UserDetail>('admin_get_user', { p_uid: id }),
      rpc<Plan[]>('admin_list_plans'),
      rpc<Feature[]>('admin_list_features'),
      rpc<AuditRow[]>('admin_audit_log', { p_target: id, p_limit: 30 }),
    ]);
  } catch (e) {
    const msg = (e as Error).message;
    if (msg === 'user_not_found') notFound();
    return <ErrorBox message={errorText(msg)} />;
  }

  const isAdmin = can(me.role, 'admin');
  const self = u.id === me.user_id;
  const blocked = isFuture(u.auth.banned_until);
  const overrides = new Map(u.overrides.map((o) => [o.feature_key, o]));
  const today = dayInput(new Date().toISOString());

  return (
    <>
      <div className="space-y-2">
        <Link href="/users" className="text-sm text-fg2 hover:underline">Back to users</Link>
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="h1 break-all">{u.email}</h1>
          {blocked && <span className="badge-bad">Blocked until {date(u.auth.banned_until)}</span>}
          {!u.auth.email_confirmed_at && <span className="badge-warn">Email not confirmed</span>}
          {u.admin_role && <span className="badge-info capitalize">{u.admin_role}</span>}
          {u.profile?.deletion_scheduled_for && <span className="badge-bad">Deletion on {date(u.profile.deletion_scheduled_for)}</span>}
        </div>
        <p className="muted select-all font-mono text-xs">{u.id}</p>
      </div>

      <div className="grid gap-5 xl:grid-cols-2">
        <Section title="Account">
          <dl className="grid grid-cols-2 gap-x-4 gap-y-3 text-sm">
            <div><dt className="label">Name</dt><dd className="text-fg">{u.profile?.display_name || '-'}</dd></div>
            <div><dt className="label">Joined</dt><dd className="num">{dateTime(u.created_at)}</dd></div>
            <div><dt className="label">Last sign-in</dt><dd className="num">{dateTime(u.auth.last_sign_in_at)}</dd></div>
            <div><dt className="label">Email confirmed</dt><dd className="num">{dateTime(u.auth.email_confirmed_at)}</dd></div>
            <div><dt className="label">Currency / country</dt><dd>{u.profile ? `${u.profile.default_currency} / ${u.profile.country_code}` : '-'}</dd></div>
            <div><dt className="label">Setup finished</dt><dd className="num">{dateTime(u.profile?.onboarding_completed_at)}</dd></div>
            <div><dt className="label">Records</dt>
              <dd className="text-fg2">{u.counts.accounts} accounts, {u.counts.transactions} transactions, {u.counts.budgets} budgets, {u.counts.debts} debts</dd></div>
            <div><dt className="label">Last entry</dt><dd className="num">{dateTime(u.last_transaction_at)}</dd></div>
          </dl>
          {isAdmin && (
            <ActionForm action={renameUser} submit="Save name" tone="ghost" inline>
              <input type="hidden" name="uid" value={u.id} />
              <div className="min-w-[200px] flex-1">
                <label className="label" htmlFor="name">Display name</label>
                <input id="name" name="name" defaultValue={u.profile?.display_name ?? ''} maxLength={100} className="input" />
              </div>
            </ActionForm>
          )}
        </Section>

        <Section title="Sign-in and password" sub="Password changes sign the user out on every phone.">
          <div className="flex flex-wrap gap-2">
            <ActionForm action={sendReset} submit="Send reset email" tone="ghost">
              <input type="hidden" name="uid" value={u.id} /><input type="hidden" name="email" value={u.email} />
            </ActionForm>
            <ActionForm action={signOutUser} submit="Sign out everywhere" tone="ghost" confirm="Sign this user out on every phone?">
              <input type="hidden" name="uid" value={u.id} />
            </ActionForm>
            {isAdmin && !u.auth.email_confirmed_at && (
              <ActionForm action={confirmEmail} submit="Mark email confirmed" tone="ghost">
                <input type="hidden" name="uid" value={u.id} />
              </ActionForm>
            )}
          </div>
          {isAdmin && (
            <ActionForm action={setPassword} submit="Set new password">
              <input type="hidden" name="uid" value={u.id} />
              <div className="grid gap-3 sm:grid-cols-2">
                <Field label="New password" htmlFor="pw"><input id="pw" name="password" type="password" minLength={8} maxLength={72} required autoComplete="new-password" className="input" /></Field>
                <Field label="Repeat password" htmlFor="pw2"><input id="pw2" name="password2" type="password" minLength={8} maxLength={72} required autoComplete="new-password" className="input" /></Field>
              </div>
              <p className="text-xs text-muted">Share it with the user privately. Ask them to change it from the app.</p>
            </ActionForm>
          )}
        </Section>

        <Section title="Plan" sub={`Now on ${u.plan.name}${u.plan.assigned ? '' : ' (default plan)'}.`}>
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <StatusBadge status={u.plan.status} />
            {u.plan.expires_at && <span className="text-fg2">Ends {dateTime(u.plan.expires_at)}</span>}
            {!u.plan.expires_at && u.plan.assigned && <span className="text-fg2">No end date</span>}
          </div>
          {isAdmin && (
            <>
              <ActionForm action={setUserPlan} submit="Save plan">
                <input type="hidden" name="uid" value={u.id} />
                <div className="grid gap-3 sm:grid-cols-3">
                  <Field label="Plan" htmlFor="plan">
                    <select id="plan" name="plan" defaultValue={u.subscription?.plan_id ?? u.plan.id} className="input">
                      {plans.map((p) => <option key={p.id} value={p.id}>{p.name}{p.is_active ? '' : ' (hidden)'}</option>)}
                    </select>
                  </Field>
                  <Field label="Status" htmlFor="status">
                    <select id="status" name="status" defaultValue={u.subscription?.status ?? 'active'} className="input">
                      {['active', 'trial', 'past_due', 'cancelled', 'expired'].map((x) => <option key={x} value={x}>{x.replace('_', ' ')}</option>)}
                    </select>
                  </Field>
                  <Field label="Ends on" htmlFor="expires" hint="Empty means no end date">
                    <input id="expires" name="expires" type="date" min={today} defaultValue={dayInput(u.subscription?.expires_at ?? null)} className="input" />
                  </Field>
                </div>
                <Field label="Note" htmlFor="plan-note"><input id="plan-note" name="note" maxLength={300} className="input" /></Field>
              </ActionForm>
              {u.plan.assigned && (
                <ActionForm action={clearUserPlan} submit="Move back to default plan" tone="ghost"
                            confirm="Remove the assigned plan? The user goes back to the default plan.">
                  <input type="hidden" name="uid" value={u.id} />
                </ActionForm>
              )}
            </>
          )}
          {u.history.length > 0 && (
            <details className="text-sm">
              <summary className="cursor-pointer text-fg2">Plan history ({u.history.length})</summary>
              <ul className="mt-2 space-y-1">
                {u.history.map((h, i) => (
                  <li key={i} className="text-fg2">
                    <span className="num text-muted">{dateTime(h.created_at)}</span> {h.action.replace(/_/g, ' ')} {h.plan ?? ''}{' '}
                    <StatusBadge status={h.status} />{h.note ? ` - ${h.note}` : ''}
                  </li>
                ))}
              </ul>
            </details>
          )}
        </Section>

        <Section title="Payments" sub="Record payments received outside the app. Never write card numbers.">
          {u.payments.length === 0 ? <p className="muted">No payments yet.</p> : (
            <div className="overflow-x-auto">
              <table className="table min-w-[520px]">
                <thead><tr><th>Date</th><th>Amount</th><th>Method</th><th>Plan</th><th>Status</th></tr></thead>
                <tbody>
                  {u.payments.map((p) => (
                    <tr key={p.id}>
                      <td className="num">{date(p.paid_at)}</td>
                      <td className="num text-fg">{money(p.amount, p.currency)}</td>
                      <td>{methodLabel(p.method)}{p.reference && <p className="text-xs text-muted">{p.reference}</p>}</td>
                      <td>{p.plan ?? '-'}</td>
                      <td><StatusBadge status={p.status} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {isAdmin && (
            <details>
              <summary className="cursor-pointer text-sm font-medium text-[#9DB8FF]">Record a payment</summary>
              <ActionForm action={recordPayment} submit="Record payment" className="mt-3">
                <input type="hidden" name="uid" value={u.id} />
                <div className="grid gap-3 sm:grid-cols-3">
                  <Field label="Amount" htmlFor="amount"><input id="amount" name="amount" inputMode="decimal" required placeholder="1500" className="input num" /></Field>
                  <Field label="Currency" htmlFor="currency"><input id="currency" name="currency" defaultValue="PKR" maxLength={3} className="input uppercase" /></Field>
                  <Field label="Method" htmlFor="method">
                    <select id="method" name="method" className="input">{PAYMENT_METHODS.map((m) => <option key={m} value={m}>{methodLabel(m)}</option>)}</select>
                  </Field>
                  <Field label="Plan" htmlFor="pay-plan">
                    <select id="pay-plan" name="plan" defaultValue={u.plan.assigned ? u.plan.id : ''} className="input">
                      <option value="">No plan</option>
                      {plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
                    </select>
                  </Field>
                  <Field label="Paid on" htmlFor="paid_at"><input id="paid_at" name="paid_at" type="date" defaultValue={today} className="input" /></Field>
                  <Field label="Status" htmlFor="pay-status">
                    <select id="pay-status" name="status" className="input">{['paid', 'pending', 'failed', 'refunded'].map((x) => <option key={x}>{x}</option>)}</select>
                  </Field>
                  <Field label="Covers from" htmlFor="period_start"><input id="period_start" name="period_start" type="date" className="input" /></Field>
                  <Field label="Covers until" htmlFor="period_end"><input id="period_end" name="period_end" type="date" className="input" /></Field>
                  <Field label="Reference" htmlFor="reference" hint="Receipt or transaction id. No card numbers.">
                    <input id="reference" name="reference" maxLength={80} className="input" />
                  </Field>
                </div>
                <Field label="Note" htmlFor="pay-note"><input id="pay-note" name="note" maxLength={300} className="input" /></Field>
                <label className="flex items-center gap-2 text-sm text-fg2">
                  <input type="checkbox" name="extend" defaultChecked className="h-4 w-4" />
                  Put the user on this plan until the &quot;covers until&quot; date
                </label>
              </ActionForm>
            </details>
          )}
        </Section>
      </div>

      <Section title="Features" sub="An override for this user wins over the plan and the global switch. Remove it to let the plan decide.">
        <div className="overflow-x-auto">
          <table className="table min-w-[720px]">
            <thead><tr><th>Feature</th><th>Now</th><th>Why</th>{isAdmin && <th>Change for this user</th>}</tr></thead>
            <tbody>
              {features.map((f) => {
                const o = overrides.get(f.key);
                const on = u.features[f.key] ?? false;
                return (
                  <tr key={f.key}>
                    <td><span className="text-fg">{f.name}</span><p className="text-xs text-muted">{f.category}</p></td>
                    <td>{on ? <span className="badge-good">On</span> : <span className="badge-bad">Off</span>}</td>
                    <td className="text-xs">
                      {o ? `Override${o.expires_at ? ` until ${date(o.expires_at)}` : ''}${o.note ? `: ${o.note}` : ''}`
                         : !f.enabled_globally ? 'Off for everyone' : 'From the plan'}
                    </td>
                    {isAdmin && (
                      <td>
                        <ActionForm action={setUserFeature} submit="Apply" tone="ghost" inline compact>
                          <input type="hidden" name="uid" value={u.id} /><input type="hidden" name="key" value={f.key} />
                          <select name="mode" aria-label={`${f.name} for this user`} defaultValue={o ? (o.enabled ? 'on' : 'off') : 'plan'} className="input w-auto">
                            <option value="plan">Plan decides</option><option value="on">Always on</option><option value="off">Always off</option>
                          </select>
                          <input name="expires" type="date" min={today} aria-label="Override ends on" defaultValue={dayInput(o?.expires_at ?? null)} className="input w-auto" />
                        </ActionForm>
                      </td>
                    )}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </Section>

      {isAdmin && (
        <Section title="Financial data" sub="Private user data. Open it only when the user asks for help. Every view is logged with your reason.">
          <FinancialView uid={u.id} />
        </Section>
      )}

      <Section title="Admin activity for this user">
        {log.length === 0 ? <p className="muted">Nothing yet.</p> : (
          <ul className="space-y-1 text-sm">
            {log.map((l) => (
              <li key={l.id} className="text-fg2">
                <span className="num text-muted">{dateTime(l.created_at)}</span> {actionLabel(l.action)}
                <span className="text-muted"> by {l.admin_email ?? 'removed admin'}</span>
              </li>
            ))}
          </ul>
        )}
      </Section>

      {isAdmin && !self && u.admin_role !== 'owner' && (
        <Section title="Danger zone" className="border-bad/40">
          {blocked ? (
            <ActionForm action={unbanUser} submit="Unblock user" tone="ghost">
              <input type="hidden" name="uid" value={u.id} />
            </ActionForm>
          ) : (
            <ActionForm action={banUser} submit="Block user" tone="danger" inline confirm="Block this user? They are signed out and cannot sign in.">
              <input type="hidden" name="uid" value={u.id} />
              <div>
                <label className="label" htmlFor="days">For</label>
                <select id="days" name="days" className="input w-auto">
                  <option value="1">1 day</option><option value="7">7 days</option><option value="30">30 days</option>
                  <option value="forever">Until unblocked</option>
                </select>
              </div>
              <div className="min-w-[200px] flex-1">
                <label className="label" htmlFor="ban-reason">Reason</label>
                <input id="ban-reason" name="reason" maxLength={300} className="input" />
              </div>
            </ActionForm>
          )}
          <ActionForm action={deleteUser} submit="Delete account and all data" tone="danger"
                      confirm="Delete this account and all of its data? This cannot be undone.">
            <input type="hidden" name="uid" value={u.id} />
            <Field label="Type the user's email to confirm" htmlFor="confirm" hint="Payment records are kept for your accounts.">
              <input id="confirm" name="confirm" required autoComplete="off" className="input" />
            </Field>
          </ActionForm>
        </Section>
      )}
    </>
  );
}
