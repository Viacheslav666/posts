'use client';

import { Button, EmptyState, Progress } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  getWallAudit,
  pauseWallAudit,
  resumeWallAudit,
  startWallAudit,
  stopWallAudit,
} from '../api/wall-audit-api';
import { jobStatusLabel } from '../model/status-labels';
import { VkChannelMultiSelect } from './vk-channel-multi-select';

const DAILY_LIMITS = [100, 200, 500, 1000, 1500, 2000] as const;

export function WallAuditPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const queryClient = useQueryClient();
  const [scope, setScope] = useState<'all' | 'selected'>('all');
  const [channelIds, setChannelIds] = useState<string[]>([]);
  const [triggerWords, setTriggerWords] = useState('');
  const [searchAds, setSearchAds] = useState(false);
  const [dailyLimit, setDailyLimit] = useState<(typeof DAILY_LIMITS)[number]>(100);

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, network: 'vk', limit: 100 }),
    enabled: canView,
  });
  const channels = useMemo(
    () =>
      (channelsQuery.data?.items ?? []).filter(
        (channel) => channel.network === 'vk' && channel.type !== 'profile',
      ),
    [channelsQuery.data?.items],
  );
  const jobQuery = useQuery({
    queryKey: queryKeys.tools.wallAudit(workspaceId),
    queryFn: () => getWallAudit(workspaceId),
    enabled: canView,
    refetchInterval: 2000,
  });
  const job = jobQuery.data?.job;
  const running = job?.status === 'queued' || job?.status === 'running';
  const paused = Boolean(job?.status?.startsWith('paused'));

  const invalidate = () => queryClient.invalidateQueries({ queryKey: queryKeys.tools.wallAudit(workspaceId) });
  const startMutation = useMutation({
    mutationFn: () =>
      startWallAudit(workspaceId, {
        scope,
        channelIds: scope === 'selected' ? channelIds : [],
        triggerWords,
        searchAds,
        dailyLimit,
      }),
    onSuccess: invalidate,
  });
  const pauseMutation = useMutation({ mutationFn: () => pauseWallAudit(workspaceId), onSuccess: invalidate });
  const resumeMutation = useMutation({ mutationFn: () => resumeWallAudit(workspaceId), onSuccess: invalidate });
  const stopMutation = useMutation({ mutationFn: () => stopWallAudit(workspaceId), onSuccess: invalidate });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  const total = Math.max(job?.communitiesTotal ?? 0, 1);
  const checked = job?.communitiesChecked ?? 0;
  const percent = Math.min(100, Math.round((checked / total) * 100));

  return (
    <div className="space-y-6" data-testid="wall-audit-page">
      <div>
        <h1 className="text-2xl font-semibold">Робот проверки стен сообществ</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Обходит стены за последние 365 дней, ищет триггерные слова и рекламные посты с ERID. Запросы к VK идут с
          паузами и дневным лимитом.
        </p>
        <p className="mt-2 text-sm">
          <Link className="text-primary underline" href={`/app/${workspaceId}/tools/wall-audit/findings`}>
            Открыть посты на проверку
          </Link>
        </p>
      </div>

      <section className="space-y-4 rounded-lg border border-border p-4">
        <fieldset className="space-y-2 text-sm">
          <legend className="font-medium">Какие сообщества обходить</legend>
          <label className="flex items-center gap-2">
            <input
              type="radio"
              name="wall-audit-scope"
              checked={scope === 'all'}
              onChange={() => setScope('all')}
              data-testid="wall-audit-scope-all"
            />
            Все подключённые сообщества
          </label>
          <label className="flex items-center gap-2">
            <input
              type="radio"
              name="wall-audit-scope"
              checked={scope === 'selected'}
              onChange={() => setScope('selected')}
              data-testid="wall-audit-scope-selected"
            />
            Выбранные сообщества
          </label>
        </fieldset>
        {scope === 'selected' ? (
          <VkChannelMultiSelect channels={channels} value={channelIds} onChange={setChannelIds} />
        ) : (
          <p className="text-sm text-muted-foreground">Подключено сообществ VK: {channels.length}</p>
        )}
        <label className="block space-y-1 text-sm">
          <span className="font-medium">Триггерные слова</span>
          <textarea
            className="min-h-28 w-full rounded-md border border-border bg-background px-3 py-2"
            value={triggerWords}
            onChange={(event) => setTriggerWords(event.target.value)}
            placeholder="По одному слову или фразе на строку, либо через запятую"
            data-testid="wall-audit-triggers"
          />
        </label>
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={searchAds}
            onChange={(event) => setSearchAds(event.target.checked)}
            data-testid="wall-audit-search-ads"
          />
          Искать ВСЕ рекламные посты
        </label>
        <label className="block space-y-1 text-sm">
          <span className="font-medium">Сообществ в день</span>
          <select
            className="h-10 w-full rounded-md border border-border bg-background px-3"
            value={dailyLimit}
            onChange={(event) => setDailyLimit(Number(event.target.value) as (typeof DAILY_LIMITS)[number])}
            data-testid="wall-audit-daily-limit"
          >
            {DAILY_LIMITS.map((limit) => (
              <option key={limit} value={limit}>
                {limit}
              </option>
            ))}
          </select>
        </label>
        {canManage ? (
          <Button
            type="button"
            data-testid="wall-audit-start"
            disabled={startMutation.isPending || running || paused}
            onClick={() => startMutation.mutate()}
          >
            Запустить обход
          </Button>
        ) : null}
        {startMutation.error ? (
          <p className="text-sm text-destructive">{getErrorMessage(startMutation.error)}</p>
        ) : null}
      </section>

      {job ? (
        <section className="space-y-3 rounded-lg border border-border p-4" data-testid="wall-audit-progress">
          <div className="flex items-start justify-between gap-3">
            <div>
              <p className="font-medium">Прогресс обхода</p>
              <p className="text-sm text-muted-foreground" data-testid="wall-audit-status">
                {jobStatusLabel(job.status)}
              </p>
            </div>
            <p className="text-sm text-muted-foreground">
              Проверено сообществ {checked} из {job.communitiesTotal ?? 0}
            </p>
          </div>
          <Progress value={percent} />
          <p className="text-sm text-muted-foreground">
            Найдено постов: {job.pendingFindings ?? job.findingsCount ?? 0}. Сегодня проверено:{' '}
            {job.communitiesCheckedToday ?? 0} из {job.dailyLimit ?? 0}.
          </p>
          {job.errorMessage ? <p className="text-sm text-destructive">{job.errorMessage}</p> : null}
          {canManage ? (
            <div className="flex flex-wrap gap-2">
              {running ? (
                <Button type="button" variant="outline" data-testid="wall-audit-pause" onClick={() => pauseMutation.mutate()}>
                  Пауза
                </Button>
              ) : null}
              {paused ? (
                <Button type="button" data-testid="wall-audit-resume" onClick={() => resumeMutation.mutate()}>
                  Продолжить
                </Button>
              ) : null}
              {running || paused ? (
                <Button type="button" variant="outline" data-testid="wall-audit-stop" onClick={() => stopMutation.mutate()}>
                  Остановить
                </Button>
              ) : null}
            </div>
          ) : null}
        </section>
      ) : null}
    </div>
  );
}
