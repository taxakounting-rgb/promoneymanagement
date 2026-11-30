import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { FormState } from '@/lib/errors';

/** Accessible success / error message for a form. */
export function FormMessage({ state, t, successText }: { state: FormState; t: Dictionary; successText?: string }) {
  if (!state) return null;
  if (!state.ok && state.error) {
    return <p role="alert" className="error-text">{t.errors[state.error]}</p>;
  }
  if (state.ok && successText) {
    return <p role="status" className="mt-2 text-sm text-income">{successText}</p>;
  }
  return null;
}
