'use client';
/** Submit button that asks for confirmation before a destructive action. */
export function ConfirmButton({ message, label, children, className = 'btn-ghost min-w-touch px-2 text-sm' }: { message: string; label: string; children: React.ReactNode; className?: string }) {
  return (
    <button type="submit" className={className} aria-label={label}
      onClick={(e) => { if (!window.confirm(message)) e.preventDefault(); }}>
      {children}
    </button>
  );
}
