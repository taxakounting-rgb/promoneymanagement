export default function Loading() {
  return (
    <div aria-busy="true" aria-live="polite" className="space-y-4">
      <div className="h-8 w-48 animate-pulse rounded-control bg-surface2" />
      <div className="grid gap-4 md:grid-cols-3">
        {[0, 1, 2].map((i) => <div key={i} className="h-32 animate-pulse rounded-card bg-surface1" />)}
      </div>
      <div className="h-64 animate-pulse rounded-card bg-surface1" />
    </div>
  );
}
