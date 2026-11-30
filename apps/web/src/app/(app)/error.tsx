'use client';
export default function AppError({ reset }: { error: Error & { digest?: string }; reset: () => void }) {
  // Details are logged server-side; users only see a friendly message.
  return (
    <div role="alert" className="card space-y-3">
      <h1 className="text-xl font-semibold">Something went wrong · کچھ غلط ہو گیا</h1>
      <p className="text-fg2">Please try again. If this keeps happening, check your connection.</p>
      <button onClick={reset} className="btn-primary">Try again · دوبارہ کوشش کریں</button>
    </div>
  );
}
