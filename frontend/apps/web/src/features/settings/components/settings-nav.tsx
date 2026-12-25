'use client';

import { cn } from '@posts/ui';
import { useTranslations } from 'next-intl';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';

const LINKS = [
  { key: 'hub', section: '' },
  { key: 'profile', section: 'profile' },
  { key: 'notifications', section: 'notifications' },
  { key: 'security', section: 'security' },
  { key: 'workspace', section: 'workspace' },
] as const;

type SettingsNavProps = {
  workspaceId: string;
};

export function SettingsNav({ workspaceId }: SettingsNavProps) {
  const t = useTranslations('settings.nav');
  const searchParams = useSearchParams();
  const section = searchParams.get('section') ?? '';

  return (
    <nav className="flex flex-wrap gap-1" aria-label={t('label')} data-testid="settings-nav">
      {LINKS.map((link) => {
        const href = link.section
          ? `/app/${workspaceId}/account?tab=settings&section=${link.section}`
          : `/app/${workspaceId}/account?tab=settings`;
        const isActive = link.section === '' ? section === '' : section === link.section;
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
