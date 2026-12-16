'use client';

import { startTransition, useActionState } from 'react';
import type { Result } from '@/app/actions';

type Action = (prev: Result, fd: FormData) => Promise<Result>;

/**
 * A form that runs a server action and shows its result next to the button.
 * It submits through onSubmit rather than the form's action prop, so the fields keep what the
 * admin typed when the server says no (React would otherwise clear them).
 */
export function ActionForm({
  action, submit, tone = 'primary', children, className = '', inline = false, confirm, compact = false,
}: {
  action: Action; submit: string; tone?: 'primary' | 'ghost' | 'danger'; children?: React.ReactNode;
  className?: string; inline?: boolean; confirm?: string; compact?: boolean;
}) {
  const [state, run, pending] = useActionState(action, {} as Result);
  const cls = tone === 'danger' ? 'btn-danger' : tone === 'ghost' ? 'btn-ghost' : 'btn-primary';
  return (
    <form
      className={`${inline ? 'flex flex-wrap items-end gap-2' : 'space-y-3'} ${className}`}
      onSubmit={(e) => {
        e.preventDefault();
        if (pending) return;
        if (confirm && !window.confirm(confirm)) return;
        const fd = new FormData(e.currentTarget);
        startTransition(() => run(fd));
      }}
    >
      {children}
      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className={cls} disabled={pending} aria-busy={pending}>
          {pending ? 'Working...' : submit}
        </button>
        {state.ok && !compact && <span role="status" className="text-sm text-good">{state.ok}</span>}
        {state.error && <span role="alert" className="text-sm text-bad">{state.error}</span>}
      </div>
    </form>
  );
}
