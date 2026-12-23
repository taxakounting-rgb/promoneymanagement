'use client';

import Link, { useLinkStatus } from 'next/link';
import { usePathname } from 'next/navigation';

const LINKS: { href: string; label: string }[] = [
  { href: '/', label: 'Dashboard' },
  { href: '/users', label: 'Users' },
  { href: '/subscriptions', label: 'Subscriptions' },
  { href: '/payments', label: 'Payments' },
  { href: '/revenue', label: 'Revenue' },
  { href: '/plans', label: 'Plans' },
  { href: '/features', label: 'Features' },
  { href: '/announcements', label: 'Announcements' },
  { href: '/settings', label: 'App settings' },
  { href: '/admins', label: 'Admins' },
  { href: '/audit', label: 'Activity log' },
];

export function Nav() {
  const path = usePathname();
  return (
    <nav aria-label="Admin sections" className="flex gap-1 overflow-x-auto md:flex-col md:overflow-visible">
      {LINKS.map((l) => {
        const active = l.href === '/' ? path === '/' : path === l.href || path.startsWith(`${l.href}/`);
        return (
          <Link
            key={l.href}
            href={l.href}
            aria-current={active ? 'page' : undefined}
            className={`whitespace-nowrap rounded-control px-3 py-2 text-sm transition-colors ${
              active ? 'bg-brand text-white' : 'text-fg2 hover:bg-surface2 hover:text-fg'
            }`}
          >
            <span className="flex items-center justify-between gap-2">{l.label}<Pending /></span>
          </Link>
        );
      })}
    </nav>
  );
}

/** A small dot while the page behind a clicked link is loading. */
function Pending() {
  const { pending } = useLinkStatus();
  return <span aria-hidden className={`h-1.5 w-1.5 rounded-full bg-current transition-opacity ${pending ? 'animate-pulse opacity-80' : 'opacity-0'}`} />;
}
