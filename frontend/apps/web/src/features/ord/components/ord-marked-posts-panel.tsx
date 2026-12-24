'use client';

import type { OrdMarkedPostRow } from '@posts/api-client';
import { EmptyState, Input, Skeleton } from '@posts/ui';
import { ClipboardList } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { useMemo, useState } from 'react';

import { useOrdMarkedPosts } from '../hooks/use-ord-queries';

type OrdMarkedPostsPanelProps = {
  workspaceId: string;
};

const MARKING_STATUSES = ['registered', 'pending', 'failed', 'error'] as const;
const AUTO_DELETE_STATUSES = [
  'pending',
  'scheduled',
  'due',
  'deleted',
  'failed',
  'skipped',
  'not_published',
] as const;

function formatWhen(value?: string): string {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('ru-RU');
}

export function OrdMarkedPostsPanel({ workspaceId }: OrdMarkedPostsPanelProps) {
  const t = useTranslations('ord.registry');
  const [q, setQ] = useState('');
  const [markingStatus, setMarkingStatus] = useState('');
  const [autoDeleteStatus, setAutoDeleteStatus] = useState('');
  const filters = useMemo(
    () => ({
      q: q.trim() || undefined,
      markingStatus: markingStatus || undefined,
      autoDeleteStatus: autoDeleteStatus || undefined,
    }),
    [autoDeleteStatus, markingStatus, q],
  );
  const registryQuery = useOrdMarkedPosts(workspaceId, filters);

  if (registryQuery.isLoading) {
    return <Skeleton className="h-40 w-full" data-testid="ord-marked-posts" />;
  }

  const items = registryQuery.data?.items ?? [];

  return (
    <div className="space-y-4" data-testid="ord-marked-posts">
      <div>
        <h2 className="text-lg font-semibold text-foreground">{t('title')}</h2>
        <p className="text-sm text-muted-foreground">{t('description')}</p>
      </div>

      <div className="grid gap-3 sm:grid-cols-3">
        <label className="flex flex-col gap-1 text-sm">
          <span>{t('search')}</span>
          <Input
            value={q}
            placeholder={t('searchPlaceholder')}
            data-testid="ord-registry-search"
            onChange={(event) => setQ(event.target.value)}
          />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          <span>{t('markingStatus')}</span>
          <select
            className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            value={markingStatus}
            data-testid="ord-registry-marking-filter"
            onChange={(event) => setMarkingStatus(event.target.value)}
          >
            <option value="">{t('statusAll')}</option>
            {MARKING_STATUSES.map((status) => (
              <option key={status} value={status}>
                {t(`marking.${status}`)}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-sm">
          <span>{t('autoDeleteStatus')}</span>
          <select
            className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            value={autoDeleteStatus}
            data-testid="ord-registry-autodelete-filter"
            onChange={(event) => setAutoDeleteStatus(event.target.value)}
          >
            <option value="">{t('statusAll')}</option>
            {AUTO_DELETE_STATUSES.map((status) => (
              <option key={status} value={status}>
                {t(`autodelete.${status}`)}
              </option>
            ))}
          </select>
        </label>
      </div>

      {items.length === 0 ? (
        <EmptyState
          icon={<ClipboardList aria-hidden />}
          title={t('emptyTitle')}
          description={t('emptyBody')}
        />
      ) : (
        <div className="overflow-x-auto rounded-md border border-border">
          <table className="min-w-full text-left text-sm" data-testid="ord-registry-table">
            <thead className="bg-muted/40 text-xs uppercase text-muted-foreground">
              <tr>
                <th className="px-3 py-2 font-medium">{t('columns.erid')}</th>
                <th className="px-3 py-2 font-medium">{t('columns.marking')}</th>
                <th className="px-3 py-2 font-medium">{t('columns.channel')}</th>
                <th className="px-3 py-2 font-medium">{t('columns.publishedAt')}</th>
                <th className="px-3 py-2 font-medium">{t('columns.autoDeleteAt')}</th>
                <th className="px-3 py-2 font-medium">{t('columns.autoDeleteStatus')}</th>
              </tr>
            </thead>
            <tbody>
              {items.map((row) => (
                <RegistryRow key={`${row.creativeId}-${row.publicationId ?? 'none'}`} row={row} />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

function labelOrRaw(
  t: ReturnType<typeof useTranslations>,
  prefix: 'marking' | 'autodelete',
  value: string | undefined,
  known: readonly string[],
): string {
  if (!value) return t('unknown');
  if (known.includes(value)) {
    return t(`${prefix}.${value}`);
  }
  return value;
}

function RegistryRow({ row }: { row: OrdMarkedPostRow }) {
  const t = useTranslations('ord.registry');
  return (
    <tr className="border-t border-border">
      <td className="px-3 py-2 font-mono text-xs">{row.erid || t('noErid')}</td>
      <td className="px-3 py-2">{labelOrRaw(t, 'marking', row.markingStatus, MARKING_STATUSES)}</td>
      <td className="px-3 py-2">{row.channelTitle || row.network || t('noChannel')}</td>
      <td className="px-3 py-2">{formatWhen(row.publishedAt) || t('notPublished')}</td>
      <td className="px-3 py-2">{formatWhen(row.autoDeleteAt) || t('noAutoDelete')}</td>
      <td className="px-3 py-2">
        {labelOrRaw(t, 'autodelete', row.autoDeleteStatus, AUTO_DELETE_STATUSES)}
      </td>
    </tr>
  );
}
