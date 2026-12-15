'use client';

import { Fragment } from 'react';

import { EmptyState, Skeleton } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { History } from 'lucide-react';
import { useTranslations } from 'next-intl';

import { queryKeys } from '@/shared/api-client';

import { listIngestRuns } from '../api/grabber-api';

type RunsHistoryProps = {
  workspaceId: string;
  ruleId: string;
};

export function RunsHistory({ workspaceId, ruleId }: RunsHistoryProps) {
  const t = useTranslations('grabber.runs');
  const query = useQuery({
    queryKey: queryKeys.ingest.runs(workspaceId, ruleId),
    queryFn: () => listIngestRuns(ruleId),
    enabled: Boolean(ruleId),
  });

  if (query.isLoading) {
    return <Skeleton className="h-32 w-full" />;
  }

  const items = query.data?.items ?? [];
  if (!items.length) {
    return (
      <EmptyState
        icon={<History className="h-6 w-6" aria-hidden />}
        title={t('emptyTitle')}
        description={t('emptyBody')}
      />
    );
  }

  return (
    <div className="overflow-x-auto" data-testid="grabber-runs-history">
      <table className="w-full min-w-[640px] text-left text-sm">
        <thead className="border-b border-border text-muted-foreground">
          <tr>
            <th className="px-2 py-2 font-medium">{t('started')}</th>
            <th className="px-2 py-2 font-medium">{t('trigger')}</th>
            <th className="px-2 py-2 font-medium">{t('status')}</th>
            <th className="px-2 py-2 font-medium">{t('new')}</th>
            <th className="px-2 py-2 font-medium">{t('deduped')}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((run) => {
            const sources = (run.sourceResults ?? []).filter((source) => source.reason);
            return (
              <Fragment key={run.id ?? run.startedAt ?? 'run'}>
                <tr className="border-b border-border/70">
                  <td className="px-2 py-2">
                    {run.startedAt
                      ? new Date(run.startedAt).toLocaleString('ru-RU')
                      : t('emptyCell')}
                  </td>
                  <td className="px-2 py-2">{triggerLabel(run.trigger, t)}</td>
                  <td className="px-2 py-2">
                    <div>{statusLabel(run.status, t)}</div>
                    {run.errorMessage ? (
                      <div className="mt-1 text-xs text-muted-foreground">{run.errorMessage}</div>
                    ) : null}
                  </td>
                  <td className="px-2 py-2">{run.itemsNew ?? 0}</td>
                  <td className="px-2 py-2">{run.itemsDeduped ?? 0}</td>
                </tr>
                {sources.length > 0 ? (
                  <tr className="border-b border-border/70">
                    <td colSpan={5} className="px-2 pb-2 text-xs text-muted-foreground">
                      {t('sources')}:{' '}
                      {sources
                        .map((source) => `${source.sourceKey || source.ownerId || t('sources')}: ${source.reason}`)
                        .join('; ')}
                    </td>
                  </tr>
                ) : null}
              </Fragment>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function statusLabel(
  status: string | null | undefined,
  t: ReturnType<typeof useTranslations<'grabber.runs'>>,
): string {
  switch (status) {
    case 'queued':
      return t('statusQueued');
    case 'running':
      return t('statusRunning');
    case 'succeeded':
      return t('statusSucceeded');
    case 'succeeded_partial':
      return t('statusPartial');
    case 'failed':
      return t('statusFailed');
    default:
      return t('statusUnknown');
  }
}

function triggerLabel(
  trigger: string | null | undefined,
  t: ReturnType<typeof useTranslations<'grabber.runs'>>,
): string {
  switch (trigger) {
    case 'scheduled':
      return t('triggerScheduled');
    case 'manual':
      return t('triggerManual');
    case 'retry':
      return t('triggerRetry');
    default:
      return t('triggerUnknown');
  }
}
