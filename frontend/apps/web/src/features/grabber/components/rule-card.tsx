'use client';

import type { Channel, GrabberRule } from '@posts/api-client';
import { Button, toast } from '@posts/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useTranslations } from 'next-intl';

import { queryKeys } from '@/shared/api-client';
import { getErrorMessage, isApiProblemError } from '@/shared/lib/errors';

import {
  archiveIngestRule,
  pauseIngestRule,
  resumeIngestRule,
  resumeIngestRuleRateLimit,
  restoreIngestRule,
  startIngestRun,
} from '../api/grabber-api';
import { isRateLimitPaused } from '../model/rate-limit-pause';
import { DeleteGrabberButton } from './delete-grabber-button';
import { RateLimitPauseBanner } from './rate-limit-pause-banner';
import { RuleStatusBadge } from './rule-status-badge';

type RuleCardProps = {
  rule: GrabberRule;
  workspaceId: string;
  channel?: Channel;
  canManage: boolean;
  archived?: boolean;
};

function sourceSummary(rule: GrabberRule): string {
  if (rule.type === 'rss') return rule.config?.rssUrl ?? '';
  if (rule.type === 'website') return (rule.config?.websiteUrls ?? []).join(', ');
  return (rule.config?.sourceIds ?? []).join(', ');
}

function enabledFilters(rule: GrabberRule): string[] {
  const filters = (rule.config?.filters ?? {}) as Record<string, unknown>;
  const labels: Array<[string, string]> = [
    ['exclude_ads', 'реклама'],
    ['exclude_reposts', 'репосты'],
    ['exclude_links', 'ссылки'],
    ['skip_if_no_text', 'без текста'],
    ['skip_if_no_media', 'без медиа'],
  ];
  return labels.filter(([key]) => filters[key] === true).map(([, label]) => label);
}

export function RuleCard({ rule, workspaceId, channel, canManage, archived = false }: RuleCardProps) {
  const t = useTranslations('grabber.rules');
  const tTypes = useTranslations('grabber.types');
  const queryClient = useQueryClient();

  const invalidate = async () => {
    await queryClient.invalidateQueries({ queryKey: queryKeys.ingest.all(workspaceId) });
  };

  const pausedByRateLimit = isRateLimitPaused(rule.rateLimitPausedUntil);
  const actionMutation = useMutation({
    mutationFn: async (action: 'pause' | 'resume' | 'archive' | 'run' | 'rateLimitResume' | 'restore') => {
      const id = rule.id!;
      if (action === 'pause') return pauseIngestRule(id);
      if (action === 'resume') return resumeIngestRule(id);
      if (action === 'rateLimitResume') return resumeIngestRuleRateLimit(id);
      if (action === 'archive') return archiveIngestRule(id);
      if (action === 'restore') return restoreIngestRule(id);
      return startIngestRun(id);
    },
    onSuccess: async (_data, action) => {
      await invalidate();
      toast({
        title:
          action === 'run'
            ? t('runSuccess')
            : action === 'pause'
              ? t('pauseSuccess')
              : action === 'resume'
                ? t('resumeSuccess')
                : action === 'rateLimitResume'
                  ? t('resumeNowSuccess')
                  : action === 'restore'
                    ? t('restoreSuccess')
                    : t('archiveSuccess'),
      });
    },
    onError: (error) => {
      const description =
        isApiProblemError(error) && error.code === 'ingest_rate_limited'
          ? t('rateLimited')
          : getErrorMessage(error);
      toast({
        variant: 'destructive',
        title: t('errorTitle'),
        description,
      });
    },
  });

  const sources = sourceSummary(rule);
  const filters = enabledFilters(rule);
  const title = channel?.title ?? rule.name;
  const created = rule.createdAt ? new Date(rule.createdAt).toLocaleDateString('ru-RU') : '';
  const paused = rule.status === 'paused' || rule.status === 'auto_paused';

  return (
    <article
      data-testid={`grabber-rule-${rule.id}`}
      className="flex flex-col gap-3 rounded-xl border border-border bg-card p-4"
    >
      <div className="flex items-start gap-3">
        {channel?.avatarUrl ? (
          // Channel avatars come from VK CDN; next/image is not configured for those hosts.
          // eslint-disable-next-line @next/next/no-img-element
          <img src={channel.avatarUrl} alt="" className="h-12 w-12 rounded-full object-cover" />
        ) : (
          <div className="flex h-12 w-12 items-center justify-center rounded-full bg-muted text-sm font-semibold">
            {(title ?? '?').slice(0, 1)}
          </div>
        )}
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <Link
              href={`/app/${workspaceId}/automations/grabber/${rule.id}`}
              className="text-base font-semibold text-foreground hover:underline"
            >
              {title}
            </Link>
            <RuleStatusBadge status={rule.status} />
            <span className="text-xs text-muted-foreground">{tTypes(rule.type ?? 'grabber')}</span>
          </div>
          {rule.name && rule.name !== title ? (
            <p className="text-sm text-muted-foreground">{rule.name}</p>
          ) : null}
          <p className="truncate text-sm text-muted-foreground">
            {t('sources')}: {sources || t('noSources')}
          </p>
          <p className="text-sm text-muted-foreground">
            {t('filters')}: {filters.length ? filters.join(', ') : t('noFilters')}
          </p>
          {created ? (
            <p className="text-xs text-muted-foreground">
              {t('created')}: {created}
            </p>
          ) : null}
        </div>
      </div>

      <RateLimitPauseBanner
        rule={rule}
        canManage={canManage}
        pending={actionMutation.isPending}
        onResumeNow={() => actionMutation.mutate('rateLimitResume')}
      />

      {canManage ? (
        <div className="flex flex-col gap-3">
          {!archived ? (
            <div className="flex flex-wrap gap-2">
              <Button
                size="sm"
                disabled={actionMutation.isPending || rule.status !== 'active' || pausedByRateLimit}
                onClick={() => actionMutation.mutate('run')}
                data-testid={`grabber-run-${rule.id}`}
              >
                {t('checkNow')}
              </Button>
              <Button size="sm" variant="outline" asChild>
                <Link
                  href={`/app/${workspaceId}/automations/grabber/${rule.id}?tab=history`}
                  data-testid={`grabber-history-${rule.id}`}
                >
                  {t('history')}
                </Link>
              </Button>
            </div>
          ) : null}

          {!archived ? (
            <label className="inline-flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                className="h-4 w-4"
                checked={!paused && rule.status === 'active'}
                disabled={actionMutation.isPending || (rule.status !== 'active' && !paused)}
                onChange={() => actionMutation.mutate(paused ? 'resume' : 'pause')}
                data-testid={`grabber-pause-${rule.id}`}
              />
              {paused ? t('resume') : t('pauseToggle')}
            </label>
          ) : null}

          <div className="flex flex-wrap gap-2">
            {!archived ? (
              <Button size="sm" asChild>
                <Link
                  href={`/app/${workspaceId}/automations/grabber/${rule.id}?tab=edit`}
                  data-testid={`grabber-edit-${rule.id}`}
                >
                  {t('edit')}
                </Link>
              </Button>
            ) : (
              <>
                <Button size="sm" variant="outline" asChild>
                  <Link href={`/app/${workspaceId}/automations/grabber/${rule.id}`}>{t('open')}</Link>
                </Button>
                <Button
                  size="sm"
                  disabled={actionMutation.isPending}
                  onClick={() => actionMutation.mutate('restore')}
                  data-testid={`grabber-restore-${rule.id}`}
                >
                  {t('restore')}
                </Button>
              </>
            )}
            {rule.id ? (
              <DeleteGrabberButton ruleId={rule.id} workspaceId={workspaceId} permanent={archived} />
            ) : null}
          </div>
        </div>
      ) : (
        <Button size="sm" variant="ghost" asChild>
          <Link href={`/app/${workspaceId}/automations/grabber/${rule.id}`}>{t('open')}</Link>
        </Button>
      )}
    </article>
  );
}
