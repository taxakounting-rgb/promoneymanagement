'use client';

import { startTransition, useActionState, useEffect, useState } from 'react';
import { bulkAction, type Result } from '@/app/actions';

export const BULK_FORM = 'bulk-users';
const boxes = () => Array.from(document.querySelectorAll<HTMLInputElement>(`input[form="${BULK_FORM}"][name="ids"]`));

/** Bulk actions for the users ticked in the table below (checkboxes are linked with form="bulk-users"). */
export function BulkBar({ plans, features, isAdmin }: {
  plans: { id: string; name: string }[]; features: { key: string; name: string }[]; isAdmin: boolean;
}) {
  const [state, run, pending] = useActionState(bulkAction, {} as Result);
  const [count, setCount] = useState(0);
  const [action, setAction] = useState(isAdmin ? 'set_plan' : 'sign_out');

  useEffect(() => {
    const update = () => setCount(boxes().filter((b) => b.checked).length);
    document.addEventListener('change', update);
    update();
    return () => document.removeEventListener('change', update);
  }, []);
  useEffect(() => {
    if (state.ok) { boxes().forEach((b) => { b.checked = false; }); setCount(0); }
  }, [state]);

  const toggleAll = (on: boolean) => { boxes().forEach((b) => { b.checked = on; }); setCount(on ? boxes().length : 0); };

  return (
    <form
      id={BULK_FORM}
      className="card flex flex-wrap items-end gap-3"
      onSubmit={(e) => {
        e.preventDefault();
        if (pending || count === 0) return;
        const label = e.currentTarget.querySelector<HTMLSelectElement>('#bulk_action')?.selectedOptions[0]?.text ?? action;
        if (!window.confirm(`${label} for ${count} selected user${count === 1 ? '' : 's'}?`)) return;
        const fd = new FormData(e.currentTarget);
        startTransition(() => run(fd));
      }}
    >
      <div className="flex items-center gap-2 self-center text-sm">
        <span className="num font-medium text-fg">{count} selected</span>
        <button type="button" className="text-[#9DB8FF] hover:underline" onClick={() => toggleAll(true)}>Select page</button>
        {count > 0 && <button type="button" className="text-fg2 hover:underline" onClick={() => toggleAll(false)}>Clear</button>}
      </div>
      <div>
        <label className="label" htmlFor="bulk_action">Do this</label>
        <select id="bulk_action" name="bulk_action" value={action} onChange={(e) => setAction(e.target.value)} className="input w-auto">
          {isAdmin && <option value="set_plan">Change plan</option>}
          {isAdmin && <option value="clear_plan">Move to default plan</option>}
          {isAdmin && <option value="set_feature">Switch a feature</option>}
          {isAdmin && <option value="ban">Block</option>}
          {isAdmin && <option value="unban">Unblock</option>}
          {isAdmin && <option value="confirm_email">Mark email confirmed</option>}
          <option value="sign_out">Sign out everywhere</option>
        </select>
      </div>
      {action === 'set_plan' && (
        <>
          <div>
            <label className="label" htmlFor="bulk_plan">Plan</label>
            <select id="bulk_plan" name="bulk_plan" className="input w-auto">
              {plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          </div>
          <div>
            <label className="label" htmlFor="bulk_expires">Ends on (optional)</label>
            <input id="bulk_expires" name="bulk_expires" type="date" className="input w-auto" />
          </div>
        </>
      )}
      {action === 'set_feature' && (
        <>
          <div>
            <label className="label" htmlFor="bulk_feature">Feature</label>
            <select id="bulk_feature" name="bulk_feature" className="input w-auto">
              {features.map((f) => <option key={f.key} value={f.key}>{f.name}</option>)}
            </select>
          </div>
          <div>
            <label className="label" htmlFor="bulk_mode">Set to</label>
            <select id="bulk_mode" name="bulk_mode" className="input w-auto">
              <option value="on">Always on</option><option value="off">Always off</option><option value="plan">Plan decides</option>
            </select>
          </div>
        </>
      )}
      {action === 'ban' && (
        <>
          <div>
            <label className="label" htmlFor="bulk_days">For</label>
            <select id="bulk_days" name="bulk_days" className="input w-auto">
              <option value="1">1 day</option><option value="7">7 days</option><option value="30">30 days</option>
              <option value="forever">Until unblocked</option>
            </select>
          </div>
          <div className="min-w-[180px] flex-1">
            <label className="label" htmlFor="bulk_reason">Reason</label>
            <input id="bulk_reason" name="bulk_reason" maxLength={300} className="input" />
          </div>
        </>
      )}
      <button type="submit" className={action === 'ban' ? 'btn-danger' : 'btn-primary'} disabled={pending || count === 0} aria-busy={pending}>
        {pending ? 'Working...' : 'Apply'}
      </button>
      {state.ok && <span role="status" className="text-sm text-good">{state.ok}</span>}
      {state.error && <span role="alert" className="text-sm text-bad">{state.error}</span>}
    </form>
  );
}
