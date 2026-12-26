'use client';

import type { VkToolsJob, VkToolsPreviewResponse, VkToolsScanFilters } from '@posts/api-client';
import { Button, ConfirmActionDialog, EmptyState, Input } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { cancelVkToolJob, deleteWall, getVkToolJob, previewWall, resumeVkToolJob } from '../api/tools-api';
import { clampLimitInput, parseLimit, VK_TOOL_LIMITS, vkLimitHint } from '../model/vk-limits';
import { JobProgressCard } from './job-progress-card';
import { VkChannelSelect } from './vk-channel-select';

const ATTACHMENT_OPTIONS = [
  { id: 'photo', label: 'С фотографиями во вложении' },
  { id: 'album', label: 'С фотоальбомом во вложении' },
  { id: 'audio', label: 'С аудиозаписями во вложении' },
  { id: 'playlist', label: 'С плейлистом во вложении' },
  { id: 'video', label: 'С видеозаписями или клипами во вложении' },
  { id: 'poll', label: 'С опросом во вложении' },
  { id: 'doc', label: 'С документами во вложении' },
  { id: 'article', label: 'Со статьями во вложении' },
  { id: 'wiki', label: 'С wiki-страницами во вложении' },
  { id: 'link', label: 'Со ссылками во вложении' },
  { id: 'none', label: 'Без вложений' },
] as const;

type SourceKind = 'wall' | 'links';
type AuthorFilter = 'all' | 'owner' | 'users';

function lines(value: string): string[] {
  return value
    .split(/\r?\n/)
    .map((item) => item.trim())
    .filter(Boolean);
}

function optionalNumber(value: string): number | undefined {
  if (!value.trim()) return undefined;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : undefined;
}

function RangeFields({
  label,
  from,
  to,
  onFrom,
  onTo,
  suffix,
}: {
  label: string;
  from: string;
  to: string;
  onFrom: (value: string) => void;
  onTo: (value: string) => void;
  suffix?: string;
}) {
  return (
    <div className="grid gap-2 md:grid-cols-[1fr_auto_1fr] md:items-end">
      <label className="space-y-1 text-sm">
        <span className="font-medium">{label} от</span>
        <Input type="number" value={from} onChange={(event) => onFrom(event.target.value)} />
      </label>
      <span className="hidden pb-2 text-sm text-muted-foreground md:block">до</span>
      <label className="space-y-1 text-sm">
        <span className="font-medium md:sr-only">{label} до</span>
        <Input type="number" value={to} onChange={(event) => onTo(event.target.value)} />
      </label>
      {suffix ? <p className="text-xs text-muted-foreground md:col-span-3">{suffix}</p> : null}
    </div>
  );
}

export function WallDeletePage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const queryClient = useQueryClient();
  const [source, setSource] = useState<SourceKind>('wall');
  const [channelId, setChannelId] = useState('');
  const [links, setLinks] = useState('');
  const [limit, setLimit] = useState('100');
  const [offset, setOffset] = useState('0');
  const [authorFilter, setAuthorFilter] = useState<AuthorFilter>('all');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [attachmentTypes, setAttachmentTypes] = useState<string[]>([]);
  const [likesFrom, setLikesFrom] = useState('');
  const [likesTo, setLikesTo] = useState('');
  const [commentsFrom, setCommentsFrom] = useState('');
  const [commentsTo, setCommentsTo] = useState('');
  const [viewsFrom, setViewsFrom] = useState('');
  const [viewsTo, setViewsTo] = useState('');
  const [repostsFrom, setRepostsFrom] = useState('');
  const [repostsTo, setRepostsTo] = useState('');
  const [likesViewsFrom, setLikesViewsFrom] = useState('');
  const [likesViewsTo, setLikesViewsTo] = useState('');
  const [commentsViewsFrom, setCommentsViewsFrom] = useState('');
  const [commentsViewsTo, setCommentsViewsTo] = useState('');
  const [repostsViewsFrom, setRepostsViewsFrom] = useState('');
  const [repostsViewsTo, setRepostsViewsTo] = useState('');
  const [allowWords, setAllowWords] = useState('');
  const [denyWords, setDenyWords] = useState('');
  const [checkRepostText, setCheckRepostText] = useState(false);
  const [preview, setPreview] = useState<VkToolsPreviewResponse | null>(null);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [job, setJob] = useState<VkToolsJob | null>(null);

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, network: 'vk', limit: 200 }),
    enabled: canView,
  });
  const channels = useMemo(
    () => (channelsQuery.data?.items ?? []).filter((channel) => channel.network === 'vk' && channel.status === 'active'),
    [channelsQuery.data?.items],
  );
  const selectedId = channelId || channels[0]?.id || '';

  const filters: VkToolsScanFilters = {
    source,
    links: source === 'links' ? lines(links) : undefined,
    from: from ? new Date(from).toISOString() : undefined,
    to: to ? new Date(`${to}T23:59:59`).toISOString() : undefined,
    limit: source === 'wall' ? parseLimit(limit, VK_TOOL_LIMITS.wall) ?? 100 : undefined,
    offset: source === 'wall' ? optionalNumber(offset) ?? 0 : undefined,
    authorFilter: source === 'wall' ? authorFilter : undefined,
    attachmentTypes: attachmentTypes.length ? attachmentTypes : undefined,
    likesFrom: optionalNumber(likesFrom),
    likesTo: optionalNumber(likesTo),
    commentsFrom: optionalNumber(commentsFrom),
    commentsTo: optionalNumber(commentsTo),
    viewsFrom: optionalNumber(viewsFrom),
    viewsTo: optionalNumber(viewsTo),
    repostsFrom: optionalNumber(repostsFrom),
    repostsTo: optionalNumber(repostsTo),
    likesViewsFrom: optionalNumber(likesViewsFrom),
    likesViewsTo: optionalNumber(likesViewsTo),
    commentsViewsFrom: optionalNumber(commentsViewsFrom),
    commentsViewsTo: optionalNumber(commentsViewsTo),
    repostsViewsFrom: optionalNumber(repostsViewsFrom),
    repostsViewsTo: optionalNumber(repostsViewsTo),
    allowWords: lines(allowWords).length ? lines(allowWords) : undefined,
    denyWords: lines(denyWords).length ? lines(denyWords) : undefined,
    checkRepostText,
  };

  const previewMutation = useMutation({
    mutationFn: () => previewWall(selectedId, filters),
    onSuccess: setPreview,
  });

  const startMutation = useMutation({
    mutationFn: () =>
      deleteWall(selectedId, { confirm: true, confirmCount: preview?.matchedCount ?? 0, filters }),
    onSuccess: (created) => {
      setJob(created);
      setConfirmOpen(false);
      void queryClient.invalidateQueries({ queryKey: queryKeys.tools.jobs(workspaceId) });
    },
  });

  useQuery({
    queryKey: queryKeys.tools.job(workspaceId, job?.id ?? ''),
    queryFn: async () => {
      const next = await getVkToolJob(workspaceId, job!.id!);
      setJob(next);
      return next;
    },
    enabled: Boolean(job?.id) && (job?.status === 'queued' || job?.status === 'running'),
    refetchInterval: 1000,
  });

  const linkCount = lines(links).length;
  const canPreview =
    Boolean(selectedId) &&
    (source === 'wall' || (linkCount > 0 && linkCount <= VK_TOOL_LIMITS.links)) &&
    !previewMutation.isPending;

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  return (
    <div className="mx-auto max-w-3xl space-y-4" data-testid="tools-wall-page">
      <div>
        <h1 className="text-2xl font-semibold">Удаление постов со стены</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Скрипт просматривает стену сообщества или профиля, находит подходящие записи и удаляет их. Можно
          очистить стену целиком или отобрать посты по дате, вложениям, показателям и словам.
        </p>
      </div>
      <div className="rounded-lg border border-destructive/40 bg-destructive/5 p-3 text-sm" data-testid="tools-wall-warning">
        Удалённые посты восстановить невозможно. Проверьте источник и фильтры перед запуском.
      </div>
      {channels.length === 0 ? (
        <EmptyState title="Нет сообществ VK" description="Подключите сообщество или профиль в разделе Группы." />
      ) : (
        <>
          <fieldset className="space-y-2 text-sm">
            <legend className="font-medium">Откуда собирать посты для удаления?</legend>
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name="wall-source"
                checked={source === 'wall'}
                onChange={() => {
                  setSource('wall');
                  setPreview(null);
                }}
              />
              Со стен сообществ или личных страниц
            </label>
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name="wall-source"
                checked={source === 'links'}
                onChange={() => {
                  setSource('links');
                  setPreview(null);
                }}
                data-testid="tools-wall-source-links"
              />
              Из постов, ссылки на которые я укажу
            </label>
          </fieldset>
          {source === 'wall' ? (
            <>
              <VkChannelSelect channels={channels} value={selectedId} onChange={setChannelId} />
              <div className="grid gap-3 md:grid-cols-2">
                <label className="space-y-1 text-sm">
                  <span className="font-medium">Удалять постов на стене группы / профиля</span>
                  <Input
                    type="number"
                    min={1}
                    max={VK_TOOL_LIMITS.wall}
                    value={limit}
                    onChange={(event) => setLimit(clampLimitInput(event.target.value, VK_TOOL_LIMITS.wall))}
                    data-testid="tools-wall-limit"
                  />
                  <span className="text-xs text-muted-foreground" data-testid="tools-wall-limit-hint">
                    По умолчанию 100. {vkLimitHint(VK_TOOL_LIMITS.wall)}
                  </span>
                </label>
                <label className="space-y-1 text-sm">
                  <span className="font-medium">Отступая от верха стены на постов</span>
                  <Input
                    type="number"
                    min={0}
                    value={offset}
                    onChange={(event) => setOffset(event.target.value)}
                    data-testid="tools-wall-offset"
                  />
                  <span className="text-xs text-muted-foreground">
                    Нужно, когда стену удаляют частями. Например, чтобы взять посты с 2000 по 3000, укажите
                    удалять 1000 и отступ 2000.
                  </span>
                </label>
              </div>
              <label className="block space-y-1 text-sm">
                <span className="font-medium">Выбираем посты</span>
                <select
                  className="h-9 w-full rounded-md border border-border bg-background px-2"
                  value={authorFilter}
                  onChange={(event) => setAuthorFilter(event.target.value as AuthorFilter)}
                  data-testid="tools-wall-author"
                >
                  <option value="all">от всех подряд</option>
                  <option value="owner">только от имени сообщества</option>
                  <option value="users">только от пользователей</option>
                </select>
              </label>
            </>
          ) : (
            <label className="block space-y-1 text-sm">
              <span className="font-medium">Ссылки на посты</span>
              <textarea
                className="min-h-32 w-full rounded-md border border-border bg-background px-3 py-2"
                value={links}
                onChange={(event) => setLinks(event.target.value)}
                placeholder={'https://vk.com/wall-123_456\nhttps://vk.ru/wall123_789'}
                data-testid="tools-wall-links"
              />
              <span className="text-xs text-muted-foreground" data-testid="tools-wall-links-hint">
                По одной ссылке вида vk.com/wall... или vk.ru/wall... на строку. {vkLimitHint(VK_TOOL_LIMITS.links)}
              </span>
            </label>
          )}
          <details className="rounded-lg border border-border p-3" open>
            <summary className="cursor-pointer font-medium">Дополнительные настройки для удаляемых постов</summary>
            <div className="mt-3 space-y-4">
              <p className="text-sm text-muted-foreground">
                Если нужно удалить все посты подряд, дополнительные фильтры можно не заполнять.
              </p>
              <div className="grid gap-3 md:grid-cols-2">
                <label className="space-y-1 text-sm">
                  <span className="font-medium">Дата от</span>
                  <Input type="date" value={from} onChange={(event) => setFrom(event.target.value)} />
                </label>
                <label className="space-y-1 text-sm">
                  <span className="font-medium">Дата до включительно</span>
                  <Input type="date" value={to} onChange={(event) => setTo(event.target.value)} />
                </label>
              </div>
              <fieldset className="space-y-2 text-sm">
                <legend className="font-medium">Фильтр по типу вложений</legend>
                <p className="text-xs text-muted-foreground">
                  Если ничего не отмечено, типы вложений не проверяются. Если отмечены, удаляются посты с любым
                  из выбранных типов.
                </p>
                {ATTACHMENT_OPTIONS.map((option) => (
                  <label key={option.id} className="flex items-center gap-2">
                    <input
                      type="checkbox"
                      checked={attachmentTypes.includes(option.id)}
                      onChange={(event) =>
                        setAttachmentTypes((current) =>
                          event.target.checked
                            ? [...current, option.id]
                            : current.filter((item) => item !== option.id),
                        )
                      }
                    />
                    {option.label}
                  </label>
                ))}
              </fieldset>
              <div className="space-y-3">
                <p className="text-sm font-medium">Фильтры по показателям постов</p>
                <RangeFields label="Лайков" from={likesFrom} to={likesTo} onFrom={setLikesFrom} onTo={setLikesTo} />
                <RangeFields
                  label="Комментариев"
                  from={commentsFrom}
                  to={commentsTo}
                  onFrom={setCommentsFrom}
                  onTo={setCommentsTo}
                />
                <RangeFields label="Просмотров" from={viewsFrom} to={viewsTo} onFrom={setViewsFrom} onTo={setViewsTo} />
                <RangeFields
                  label="Репостов"
                  from={repostsFrom}
                  to={repostsTo}
                  onFrom={setRepostsFrom}
                  onTo={setRepostsTo}
                />
              </div>
              <div className="space-y-3">
                <p className="text-sm font-medium">Отношение показателей к просмотрам, %</p>
                <RangeFields
                  label="Лайков / просмотров"
                  from={likesViewsFrom}
                  to={likesViewsTo}
                  onFrom={setLikesViewsFrom}
                  onTo={setLikesViewsTo}
                  suffix="Значения указываются в процентах."
                />
                <RangeFields
                  label="Комментариев / просмотров"
                  from={commentsViewsFrom}
                  to={commentsViewsTo}
                  onFrom={setCommentsViewsFrom}
                  onTo={setCommentsViewsTo}
                />
                <RangeFields
                  label="Репостов / просмотров"
                  from={repostsViewsFrom}
                  to={repostsViewsTo}
                  onFrom={setRepostsViewsFrom}
                  onTo={setRepostsViewsTo}
                />
              </div>
              <label className="block space-y-1 text-sm">
                <span className="font-medium">Разрешённые слова</span>
                <textarea
                  className="min-h-24 w-full rounded-md border border-border bg-background px-3 py-2"
                  value={allowWords}
                  onChange={(event) => setAllowWords(event.target.value)}
                  data-testid="tools-wall-allow-words"
                />
                <span className="text-xs text-muted-foreground">
                  Удалять только посты, в тексте которых есть эти слова. По одному слову или фразе на строку.
                </span>
              </label>
              <label className="block space-y-1 text-sm">
                <span className="font-medium">Минус-слова</span>
                <textarea
                  className="min-h-24 w-full rounded-md border border-border bg-background px-3 py-2"
                  value={denyWords}
                  onChange={(event) => setDenyWords(event.target.value)}
                  data-testid="tools-wall-deny-words"
                />
                <span className="text-xs text-muted-foreground">
                  Если в тексте есть эти слова, пост удалён не будет. По одному слову или фразе на строку.
                </span>
              </label>
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={checkRepostText}
                  onChange={(event) => setCheckRepostText(event.target.checked)}
                />
                Проверять разрешённые или минус-слова не только в текстах постов, но и в текстах репостов
              </label>
            </div>
          </details>
          <div className="flex gap-2">
            <Button
              type="button"
              variant="outline"
              data-testid="tools-preview"
              disabled={!canPreview}
              onClick={() => previewMutation.mutate()}
            >
              Посчитать совпадения
            </Button>
            <Button
              type="button"
              data-testid="tools-start-delete"
              disabled={!canManage || !preview || (preview.matchedCount ?? 0) <= 0 || startMutation.isPending}
              onClick={() => setConfirmOpen(true)}
            >
              Удалить
            </Button>
          </div>
        </>
      )}
      {previewMutation.isError || startMutation.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(previewMutation.error ?? startMutation.error)}
        </p>
      ) : null}
      {preview ? (
        <div className="rounded-lg border border-border p-4" data-testid="tools-preview-result">
          <p className="font-medium">Найдено: {preview.matchedCount}</p>
          <ul className="mt-2 space-y-1 text-sm text-muted-foreground">
            {(preview.sample ?? []).map((item) => (
              <li key={item.id}>{item.title}</li>
            ))}
          </ul>
        </div>
      ) : null}
      {job ? (
        <JobProgressCard
          job={job}
          canManage={canManage}
          onCancel={() => {
            if (!job.id) return;
            void cancelVkToolJob(workspaceId, job.id).then(setJob);
          }}
          onResume={() => {
            if (!job.id) return;
            void resumeVkToolJob(workspaceId, job.id).then(setJob);
          }}
        />
      ) : null}
      <ConfirmActionDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title="Подтвердите удаление"
        description={`Будет удалено постов: ${preview?.matchedCount ?? 0}. Удалённые записи восстановить невозможно.`}
        confirmLabel="Удалить найденные посты"
        cancelLabel="Отмена"
        confirmTestId="tools-confirm-delete"
        busy={startMutation.isPending}
        onConfirm={() => startMutation.mutate()}
      />
    </div>
  );
}
