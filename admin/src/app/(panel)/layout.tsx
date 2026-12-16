import { whoami } from '@/lib/admin';
import { signOut } from '../actions';
import { Nav } from '@/components/Nav';

export const dynamic = 'force-dynamic';

export default async function PanelLayout({ children }: { children: React.ReactNode }) {
  const me = await whoami();
  if (!me) {
    return (
      <main className="flex min-h-dvh items-center justify-center p-4">
        <div className="card max-w-md space-y-4 text-center">
          <h1 className="h1">No admin access</h1>
          <p className="muted">
            This account is signed in but is not an admin. Ask an owner to add you under Admins, or add the first owner
            from the Supabase SQL Editor (see the admin README).
          </p>
          <form action={signOut}>
            <button className="btn-ghost" type="submit">Sign out</button>
          </form>
        </div>
      </main>
    );
  }
  return (
    <div className="mx-auto flex min-h-dvh max-w-[1400px] flex-col md:flex-row">
      <aside className="border-b border-line p-3 md:sticky md:top-0 md:h-dvh md:w-56 md:shrink-0 md:border-b-0 md:border-r md:p-4">
        <p className="mb-3 hidden px-3 text-lg font-bold md:block">
          <span className="text-[#9DB8FF]">Pro</span>Money <span className="text-sm font-medium text-muted">Admin</span>
        </p>
        <Nav />
        <div className="mt-4 hidden space-y-2 px-3 md:block">
          <p className="truncate text-xs text-muted" title={me.email}>{me.email}</p>
          <span className="badge-info capitalize">{me.role}</span>
          <form action={signOut}>
            <button className="mt-2 text-sm text-fg2 underline-offset-2 hover:underline" type="submit">Sign out</button>
          </form>
        </div>
      </aside>
      <main className="min-w-0 flex-1 space-y-5 p-4 md:p-6">{children}</main>
    </div>
  );
}
