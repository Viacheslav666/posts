'use client';

import { cn } from '@posts/ui';
import { useTranslations } from 'next-intl';
import Link from 'next/link';
import { usePathname } from 'next/navigation';

const LINKS = [
  { key: 'hub', href: '' },
  { key: 'profile', href: '/profile' },
  { key: 'tariffs', href: '/billing', external: true },
  { key: 'payments', href: '/billing#billing-payments', external: true },
  { key: 'notifications', href: '/notifications' },
  { key: 'security', href: '/security' },
  { key: 'workspace', href: '/workspace' },
] as const;

type SettingsNavProps = {
  workspaceId: string;
};

export function SettingsNav({ workspaceId }: SettingsNavProps) {
  const t = useTranslations('settings.nav');
  const pathname = usePathname();
  const base = `/app/${workspaceId}/cabinet`;

  return (
    <nav className="flex flex-wrap gap-1" aria-label={t('label')} data-testid="settings-nav">
      {LINKS.map((link) => {
        const href = 'external' in link && link.external ? `/app/${workspaceId}${link.href}` : `${base}${link.href}`;
        const pathOnly = href.split('#')[0] ?? href;
        const isActive =
          link.href === ''
            ? pathname === base || pathname === `${base}/`
            : pathname === pathOnly || pathname.startsWith(`${pathOnly}/`);
        return (
          <Link
            key={link.key}
            href={href}
            className={cn(
              'rounded-md px-3 py-1.5 text-sm font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
              isActive
                ? 'bg-primary/10 text-primary'
                : 'text-muted-foreground hover:bg-muted hover:text-foreground',
            )}
            aria-current={isActive ? 'page' : undefined}
          >
            {t(link.key)}
          </Link>
        );
      })}
    </nav>
  );
}
