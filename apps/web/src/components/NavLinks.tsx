'use client';
import Link from 'next/link';
import { usePathname } from 'next/navigation';

type Item = { href: string; label: string; icon: string };

export function NavLinks({ items, variant }: { items: Item[]; variant: 'sidebar' | 'bottom' }) {
  const path = usePathname();
  if (variant === 'bottom') {
    return (
      <ul className="grid grid-cols-4">
        {items.map((i) => {
          const active = path.startsWith(i.href);
          return (
            <li key={i.href}>
              <Link href={i.href} aria-current={active ? 'page' : undefined}
                className={`flex min-h-[56px] flex-col items-center justify-center gap-0.5 text-xs ${active ? 'text-income' : 'text-fg2'}`}>
                <span aria-hidden className="text-lg leading-none">{i.icon}</span>{i.label}
              </Link>
            </li>
          );
        })}
      </ul>
    );
  }
  return (
    <ul className="space-y-1">
      {items.map((i) => {
        const active = path.startsWith(i.href);
        return (
          <li key={i.href}>
            <Link href={i.href} aria-current={active ? 'page' : undefined}
              className={`flex min-h-touch items-center gap-3 rounded-control px-3 ${active ? 'bg-surface2 text-fg' : 'text-fg2 hover:bg-surface2'}`}>
              <span aria-hidden>{i.icon}</span>{i.label}
            </Link>
          </li>
        );
      })}
    </ul>
  );
}
