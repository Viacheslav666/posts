'use client';

import { Button, EmptyState, Input, Progress } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useEffect, useMemo, useRef, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  getWallAudit,
  resetWallAudit,
  saveWallAuditSettings,
  startWallAudit,
  stopWallAudit,
} from '../api/wall-audit-api';
import { jobStatusLabel } from '../model/status-labels';
import { VkChannelMultiSelect } from './vk-channel-multi-select';
import { WallAuditGroupsTable } from './wall-audit-groups-table';

const DAILY_LIMITS = [100, 200, 500, 1000, 1500, 2000] as const;

function isoDateMonthsAgo(months: number): string {
  const date = new Date();
  date.setMonth(date.getMonth() - months);
  return date.toISOString().slice(0, 10);
}

const DATE_PRESETS = [
  { id: 'month', label: 'За последний месяц', months: 1 },
  { id: 'half-year', label: 'Полгода', months: 6 },
  { id: 'year', label: 'Год', months: 12 },
  { id: 'two-years', label: '2 года', months: 24 },
] as const;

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
  const [postedFrom, setPostedFrom] = useState(isoDateMonthsAgo(12));
  const [postedTo, setPostedTo] = useState('');
  const hydratedJobId = useRef<string | null>(null);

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
  const finished = job?.status === 'succeeded' || job?.status === 'cancelled' || job?.status === 'failed';
  const settingsBody = {
    scope,
    channelIds: scope === 'selected' ? channelIds : [],
    triggerWords,
    searchAds,
    dailyLimit,
    postedFrom,
    postedTo: postedTo || undefined,
  };

  useEffect(() => {
    if (!job?.id) {
      return;
    }
    if (hydratedJobId.current === job.id && !running) {
      return;
    }
    hydratedJobId.current = job.id;
    setScope(job.scope === 'selected' ? 'selected' : 'all');
    setChannelIds((job.channelIds ?? []).map(String));
    setTriggerWords((job.triggerWords ?? []).join('\n'));
    setSearchAds(Boolean(job.searchAds));
    if (job.dailyLimit && DAILY_LIMITS.includes(job.dailyLimit as (typeof DAILY_LIMITS)[number])) {
      setDailyLimit(job.dailyLimit as (typeof DAILY_LIMITS)[number]);
    }
    if (job.postedFrom) {
      setPostedFrom(job.postedFrom);
    }
    setPostedTo(job.postedTo ?? '');
  }, [job, running]);

  const invalidate = () => queryClient.invalidateQueries({ queryKey: queryKeys.tools.all(workspaceId) });
  const startMutation = useMutation({
    mutationFn: () => startWallAudit(workspaceId, settingsBody),
    onSuccess: invalidate,
  });
  const saveMutation = useMutation({
    mutationFn: () => saveWallAuditSettings(workspaceId, settingsBody),
    onSuccess: (saved) => {
      hydratedJobId.current = saved.id ?? hydratedJobId.current;
      invalidate();
    },
  });
  const stopMutation = useMutation({ mutationFn: () => stopWallAudit(workspaceId), onSuccess: invalidate });
  const resetMutation = useMutation({ mutationFn: () => resetWallAudit(workspaceId), onSuccess: invalidate });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  const total = job?.communitiesTotal ?? 0;
  const checked = job?.communitiesChecked ?? 0;
  const remaining = job?.communitiesRemaining ?? Math.max(total - checked, 0);
  const percent = total <= 0 ? 0 : Math.min(100, Math.round((checked / total) * 100));
  const formLocked = running;

  return (
    <div className="space-y-6" data-testid="wall-audit-page">
      <div>
        <h1 className="text-2xl font-semibold">Робот проверки стен сообществ</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Обходит стены выбранных сообществ по очереди, ищет триггерные слова и рекламные посты с ERID. Цены вида «от
          5000» ищутся, только если в списке триггеров указано «от». Запросы к VK идут с паузами и дневным лимитом.
        </p>
        <p className="mt-2 text-sm">
          <Link className="text-primary underline" href={`/app/${workspaceId}/tools/wall-audit/findings`}>
            Открыть посты на проверку
          </Link>
        </p>
      </div>

      <section className="space-y-4 rounded-lg border border-border p-4">
        <fieldset className="space-y-2 text-sm" disabled={formLocked}>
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
            disabled={formLocked}
          />
        </label>
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={searchAds}
            onChange={(event) => setSearchAds(event.target.checked)}
            data-testid="wall-audit-search-ads"
            disabled={formLocked}
          />
          Искать ВСЕ рекламные посты
        </label>
        <div className="grid gap-3 sm:grid-cols-2">
          <label className="block space-y-1 text-sm">
            <span className="font-medium">С</span>
            <Input
              type="date"
              value={postedFrom}
              onChange={(event) => setPostedFrom(event.target.value)}
              data-testid="wall-audit-posted-from"
              disabled={formLocked}
            />
          </label>
          <label className="block space-y-1 text-sm">
            <span className="font-medium">До</span>
            <Input
              type="date"
              value={postedTo}
              onChange={(event) => setPostedTo(event.target.value)}
              data-testid="wall-audit-posted-to"
              disabled={formLocked}
            />
          </label>
        </div>
        <p className="text-sm text-muted-foreground">
          Если дата «До» пустая, робот проверяет стену с сегодняшнего дня назад до даты «С».
        </p>
        <div className="flex flex-wrap gap-2" data-testid="wall-audit-date-presets">
          {DATE_PRESETS.map((preset) => (
            <Button
              key={preset.id}
              type="button"
              variant="outline"
              disabled={formLocked}
              data-testid={`wall-audit-preset-${preset.id}`}
              onClick={() => {
                setPostedFrom(isoDateMonthsAgo(preset.months));
                setPostedTo('');
              }}
            >
              {preset.label}
            </Button>
          ))}
        </div>
        <label className="block space-y-1 text-sm">
          <span className="font-medium">Сообществ в день</span>
          <select
            className="h-10 w-full rounded-md border border-border bg-background px-3"
            value={dailyLimit}
            onChange={(event) => setDailyLimit(Number(event.target.value) as (typeof DAILY_LIMITS)[number])}
            data-testid="wall-audit-daily-limit"
            disabled={formLocked}
          >
            {DAILY_LIMITS.map((limit) => (
              <option key={limit} value={limit}>
                {limit}
              </option>
            ))}
          </select>
        </label>
        {canManage ? (
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-save"
              disabled={formLocked || saveMutation.isPending}
              onClick={() => saveMutation.mutate()}
            >
              Сохранить настройки
            </Button>
            <Button
              type="button"
              data-testid="wall-audit-start"
              disabled={startMutation.isPending || running}
              onClick={() => startMutation.mutate()}
            >
              Запустить
            </Button>
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-stop"
              disabled={!running || stopMutation.isPending}
              onClick={() => stopMutation.mutate()}
            >
              Остановить
            </Button>
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-reset"
              disabled={!job || resetMutation.isPending}
              onClick={() => resetMutation.mutate()}
            >
              Начать новый круг
            </Button>
          </div>
        ) : null}
        {startMutation.error || saveMutation.error || stopMutation.error || resetMutation.error ? (
          <p className="text-sm text-destructive">
            {getErrorMessage(startMutation.error ?? saveMutation.error ?? stopMutation.error ?? resetMutation.error)}
          </p>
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
            <p className="text-sm text-muted-foreground" data-testid="wall-audit-progress-counts">
              Проанализировано: {checked} из {total}. Осталось: {remaining}.
            </p>
          </div>
          <Progress value={percent} />
          <p className="text-sm text-muted-foreground">
            Найдено постов: {job.pendingFindings ?? job.findingsCount ?? 0}. Сегодня проверено:{' '}
            {job.communitiesCheckedToday ?? 0} из {job.dailyLimit ?? 0}.
            {job.postedFrom ? ` Анализ с ${job.postedFrom}` : ''}
            {job.postedTo ? ` до ${job.postedTo}.` : job.postedFrom ? '.' : ''}
          </p>
          {job.errorMessage ? <p className="text-sm text-destructive">{job.errorMessage}</p> : null}
          {finished ? (
            <p className="text-sm text-muted-foreground">Круг завершён. Можно начать новый круг или запустить обход снова.</p>
          ) : null}
        </section>
      ) : null}

      <WallAuditGroupsTable
        workspaceId={workspaceId}
        canManage={canManage}
        running={running}
        settingsBody={settingsBody}
      />
    </div>
  );
}
