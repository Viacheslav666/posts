'use client';

import type { Channel } from '@posts/api-client';
import { Button, EmptyState, Skeleton } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { ShieldOff, Workflow } from 'lucide-react';
import Link from 'next/link';
import { useMemo, useState } from 'react';
import { useTranslations } from 'next-intl';

import { getAccountOverview } from '@/features/account/api/account-api';
import { PlanLimitPaywall } from '@/features/billing/components/plan-limit-paywall';
import { useBillingUsage } from '@/features/billing/hooks/use-billing-queries';
import { formatKopecks } from '@/features/billing/model/money';
import { isAtLimit } from '@/features/billing/model/limits';
import { listChannels } from '@/features/channels/api/channels-api';
import { listProjects } from '@/features/workspace/api/workspace-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { listIngestRules } from '../api/grabber-api';
import { ModerationQueue } from './moderation-queue';
import { RuleCard } from './rule-card';
import { RuleForm } from './rule-form';

type GrabberPageProps = {
  workspaceId: string;
  initialTab?: 'queue' | 'home';
};

function scanIntervalLabel(minutes: number | undefined): string {
  const value = minutes && minutes > 0 ? minutes : 180;
  return `≈ ${value} минут`;
}

export function GrabberPage({ workspaceId, initialTab = 'home' }: GrabberPageProps) {
  const t = useTranslations('grabber');
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const canModerate = useCan('automations.moderate', workspaceId);
  const canBilling = useCan('billing.view', workspaceId);
  const usage = useBillingUsage(workspaceId, canBilling);
  const grabberMetric = usage.metrics.find((metric) => metric.key === 'grabber_rules');
  const atGrabberLimit = grabberMetric
    ? isAtLimit(grabberMetric.used, grabberMetric.limit)
    : false;
  const [query, setQuery] = useState('');

  const projectsQuery = useQuery({
    queryKey: queryKeys.projects.list(workspaceId),
    queryFn: () => listProjects(workspaceId),
    enabled: canView,
  });
  const project = projectsQuery.data?.items?.[0];
  const projectId = project?.id;

  const rulesQuery = useQuery({
    queryKey: queryKeys.ingest.rules(workspaceId, projectId ?? '', {}),
    queryFn: () => listIngestRules({ workspaceId, projectId: projectId!, limit: 100 }),
    enabled: canView && Boolean(projectId),
  });

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });

  const accountQuery = useQuery({
    queryKey: ['account', 'overview', workspaceId],
    queryFn: () => getAccountOverview(workspaceId),
    enabled: canView,
  });

  const rules = useMemo(() => rulesQuery.data?.items ?? [], [rulesQuery.data?.items]);
  const activeRules = useMemo(
    () => rules.filter((rule) => rule.status !== 'archived'),
    [rules],
  );
  const visibleRules = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('ru-RU');
    if (!needle) return activeRules;
    return activeRules.filter((rule) => {
      const haystack = [rule.name, rule.config?.rssUrl, ...(rule.config?.sourceIds ?? [])]
        .filter(Boolean)
        .join(' ')
        .toLocaleLowerCase('ru-RU');
      return haystack.includes(needle);
    });
  }, [activeRules, query]);
  const channelsById = useMemo(() => {
    const result = new Map<string, Channel>();
    for (const channel of channelsQuery.data?.items ?? []) {
      if (channel.id) result.set(channel.id, channel);
    }
    return result;
  }, [channelsQuery.data?.items]);

  const intervalMinutes = activeRules[0]?.config?.scanIntervalMinutes;
  const balanceKopecks =
    accountQuery.data?.subscription?.balanceKopecks ?? usage.wallet?.balanceKopecks ?? 0;
  const limitUsed = grabberMetric?.used ?? activeRules.length;
  const limitMax = grabberMetric?.limit;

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
    return (
      <div className="space-y-4" data-testid="grabber-loading">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  if (initialTab === 'queue') {
    return (
      <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="grabber-page">
        <header>
          <p className="text-sm text-muted-foreground">{t('eyebrow')}</p>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
        </header>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" size="sm" asChild>
            <Link href={`/app/${workspaceId}/automations/grabber`}>{t('backHome')}</Link>
          </Button>
        </div>
        <div data-testid="grabber-tab-queue">
          <ModerationQueue
            channels={channelsQuery.data?.items ?? []}
            workspaceId={workspaceId}
            rules={activeRules}
            canModerate={canModerate}
          />
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-6" data-testid="grabber-page">
      <header className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <p className="text-sm text-muted-foreground">{t('eyebrow')}</p>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
          <p className="mt-1 max-w-2xl text-sm text-muted-foreground">{t('description')}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" size="sm" asChild>
            <Link href={`/app/${workspaceId}/automations/grabber?tab=queue`} data-testid="grabber-tab-queue">
              {t('tabs.queue')}
            </Link>
          </Button>
          <Button variant="outline" size="sm" asChild>
            <Link href={`/app/${workspaceId}/automations/grabber/archive`}>{t('archiveLink')}</Link>
          </Button>
        </div>
      </header>

      <section className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4" data-testid="grabber-kpi">
        <article className="rounded-xl border border-border bg-card p-4">
          <p className="text-sm text-muted-foreground">{t('kpi.limit')}</p>
          <p className="mt-1 text-2xl font-semibold" data-testid="grabber-kpi-limit">
            {limitMax == null ? `${limitUsed}` : `${limitUsed} из ${limitMax}`}
          </p>
          <Link
            href={`/app/${workspaceId}/account?tab=tariffs`}
            className="mt-2 inline-block text-sm text-primary underline-offset-2 hover:underline"
            data-testid="grabber-kpi-change-plan"
          >
            {t('kpi.change')}
          </Link>
        </article>
        <article className="rounded-xl border border-border bg-card p-4">
          <p className="text-sm text-muted-foreground">{t('kpi.count')}</p>
          <p className="mt-1 text-2xl font-semibold" data-testid="grabber-kpi-count">
            {activeRules.length}
          </p>
        </article>
        <article className="rounded-xl border border-border bg-card p-4">
          <p className="text-sm text-muted-foreground">{t('kpi.balance')}</p>
          <p className="mt-1 text-2xl font-semibold" data-testid="grabber-kpi-balance">
            {formatKopecks(balanceKopecks)}
          </p>
        </article>
        <article className="rounded-xl border border-border bg-card p-4">
          <p className="text-sm text-muted-foreground">{t('kpi.interval')}</p>
          <p className="mt-1 text-2xl font-semibold" data-testid="grabber-kpi-interval">
            {scanIntervalLabel(intervalMinutes)}
          </p>
        </article>
      </section>

      {atGrabberLimit ? (
        <PlanLimitPaywall
          workspaceId={workspaceId}
          limitKey="grabber_rules"
          used={grabberMetric?.used}
          limit={grabberMetric?.limit ?? undefined}
        />
      ) : null}

      <div className="grid gap-6 lg:grid-cols-2">
        <section className="rounded-xl border border-border bg-card p-4" data-testid="grabber-create-panel">
          <h2 className="text-center text-lg font-semibold">{t('createPanel')}</h2>
          {canManage && project && !atGrabberLimit ? (
            <div className="mt-4">
              <RuleForm
                workspaceId={workspaceId}
                project={project}
                channels={channelsQuery.data?.items ?? []}
                compact
                stayOnSuccess
              />
            </div>
          ) : (
            <p className="mt-3 text-sm text-muted-foreground">{t('createUnavailable')}</p>
          )}
        </section>

        <section aria-label={t('activeCommunities')} data-testid="grabber-rules-list">
          <h2 className="text-center text-lg font-semibold">{t('activeCommunities')}</h2>
          <input
            className="mt-3 w-full rounded-md border border-input bg-background px-3 py-2 text-sm"
            placeholder={t('searchPlaceholder')}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            data-testid="grabber-search"
          />
          {visibleRules.length === 0 ? (
            <div className="mt-4">
              <EmptyState
                icon={<Workflow className="h-6 w-6" aria-hidden />}
                title={t('emptyRulesTitle')}
                description={t('emptyRulesBody')}
              />
            </div>
          ) : (
            <div className="mt-4 space-y-3">
              {visibleRules.map((rule) => (
                <RuleCard
                  key={rule.id}
                  rule={rule}
                  workspaceId={workspaceId}
                  channel={rule.targetChannelId ? channelsById.get(rule.targetChannelId) : undefined}
                  canManage={canManage}
                />
              ))}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
