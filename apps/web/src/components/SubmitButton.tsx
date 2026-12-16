'use client';
import { useFormStatus } from 'react-dom';

export function SubmitButton({ children, className = 'btn-primary w-full', pendingLabel, name, value }: {
  children: React.ReactNode; className?: string; pendingLabel?: string; name?: string; value?: string;
}) {
  const { pending } = useFormStatus();
  return (
    <button type="submit" name={name} value={value} className={className} disabled={pending} aria-busy={pending}>
      {pending && pendingLabel ? pendingLabel : children}
    </button>
  );
}
