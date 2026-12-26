'use client';

import type { Channel } from '@posts/api-client';
import { Button, EmptyState, Skeleton } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { Archive, ShieldOff } from 'lucide-react';
import Link from 'next/link';
import { useMemo } from 'react';
import { useTranslations } from 'next-intl';

import { listChannels } from '@/features/channels/api/channels-api';
import { listProjects } from '@/features/workspace/api/workspace-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { listIngestRules } from '../api/grabber-api';
import { RuleCard } from './rule-card';

type GrabberArchivePageProps = {
  workspaceId: string;
};

export function GrabberArchivePage({ workspaceId }: GrabberArchivePageProps) {
  const t = useTranslations('grabber');
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);

  const projectsQuery = useQuery({
    queryKey: queryKeys.projects.list(workspaceId),
    queryFn: () => listProjects(workspaceId),
    enabled: canView,
  });
  const projectId = projectsQuery.data?.items?.[0]?.id;

  const rulesQuery = useQuery({
    queryKey: queryKeys.ingest.rules(workspaceId, projectId ?? '', { archive: true }),
    queryFn: () => listIngestRules({ workspaceId, projectId: projectId!, limit: 100 }),
    enabled: canView && Boolean(projectId),
  });

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });

  const archived = useMemo(
    () => (rulesQuery.data?.items ?? []).filter((rule) => rule.status === 'archived'),
    [rulesQuery.data?.items],
  );
  const channelsById = useMemo(() => {
    const result = new Map<string, Channel>();
    for (const channel of channelsQuery.data?.items ?? []) {
      if (channel.id) result.set(channel.id, channel);
    }
    return result;
  }, [channelsQuery.data?.items]);

  if (!canView) {
    return (
      <EmptyState
        icon={<ShieldOff className="h-6 w-6" aria-hidden />}
        title={t('forbiddenTitle')}
        description={t('forbiddenBody')}
      />
    );
  }

  if (projectsQuery.isLoading || rulesQuery.isLoading) {
    return <Skeleton className="h-64 w-full" />;
  }

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="grabber-archive-page">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <p className="text-sm text-muted-foreground">{t('eyebrow')}</p>
          <h1 className="text-2xl font-semibold tracking-tight">{t('archiveTitle')}</h1>
          <p className="mt-1 text-sm text-muted-foreground">{t('archiveDescription')}</p>
        </div>
        <Button variant="outline" size="sm" asChild>
          <Link href={`/app/${workspaceId}/automations/grabber`}>{t('backHome')}</Link>
        </Button>
      </header>

      {archived.length === 0 ? (
        <EmptyState
          icon={<Archive className="h-6 w-6" aria-hidden />}
          title={t('archiveEmptyTitle')}
          description={t('archiveEmptyBody')}
        />
      ) : (
        <div className="space-y-3" data-testid="grabber-archive-list">
          {archived.map((rule) => (
            <RuleCard
              key={rule.id}
              rule={rule}
              workspaceId={workspaceId}
              channel={rule.targetChannelId ? channelsById.get(rule.targetChannelId) : undefined}
              canManage={canManage}
              archived
            />
          ))}
        </div>
      )}
    </div>
  );
}
