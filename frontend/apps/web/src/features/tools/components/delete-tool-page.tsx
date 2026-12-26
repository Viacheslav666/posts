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

import {
  cancelVkToolJob,
  cleanupMembers,
  deletePhotos,
  deleteVideos,
  deleteWall,
  getVkToolJob,
  listPhotoAlbums,
  previewMembers,
  previewPhotos,
  previewVideos,
  previewWall,
  resumeVkToolJob,
} from '../api/tools-api';
import { clampLimitInput, parseLimit, VK_TOOL_LIMITS, vkLimitHint } from '../model/vk-limits';
import { JobProgressCard } from './job-progress-card';
import { VkChannelSelect } from './vk-channel-select';

export type DeleteToolKind = 'wall' | 'photos' | 'videos' | 'members';

const COPY: Record<
  DeleteToolKind,
  { title: string; description: string; confirm: string }
> = {
  wall: {
    title: 'Массовое удаление постов со стены',
    description: 'Сначала посчитайте совпадения, затем подтвердите удаление. Задача идёт в фоне с лимитом запросов.',
    confirm: 'Удалить найденные посты',
  },
  photos: {
    title: 'Удаление фотографий ВК',
    description: 'Выберите альбом, период и лимит. Удаление запускается только после подтверждения количества.',
    confirm: 'Удалить найденные фотографии',
  },
  videos: {
    title: 'Удаление видеозаписей ВК',
    description: 'Отфильтруйте ролики по дате, слову и лимиту, затем подтвердите удаление.',
    confirm: 'Удалить найденные видеозаписи',
  },
  members: {
    title: 'Чистка удалённых и забаненных участников',
    description: 'Инструмент ищет аккаунты со статусом deleted или banned и исключает их из сообщества.',
    confirm: 'Исключить найденных участников',
  },
};

const LIMIT_BY_KIND: Record<DeleteToolKind, number> = {
  wall: VK_TOOL_LIMITS.wall,
  photos: VK_TOOL_LIMITS.photos,
  videos: VK_TOOL_LIMITS.videos,
  members: VK_TOOL_LIMITS.members,
};

type DeleteToolPageProps = {
  workspaceId: string;
  kind: DeleteToolKind;
};

export function DeleteToolPage({ workspaceId, kind }: DeleteToolPageProps) {
  const copy = COPY[kind];
  const maxLimit = LIMIT_BY_KIND[kind];
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const queryClient = useQueryClient();
  const [channelId, setChannelId] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [keyword, setKeyword] = useState('');
  const [limit, setLimit] = useState('');
  const [albumId, setAlbumId] = useState('wall');
  const [onlyReposts, setOnlyReposts] = useState(false);
  const [onlyWithLinks, setOnlyWithLinks] = useState(false);
  const [preview, setPreview] = useState<VkToolsPreviewResponse | null>(null);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [job, setJob] = useState<VkToolsJob | null>(null);

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, network: 'vk', limit: 100 }),
    enabled: canView,
  });
  const channels = useMemo(
    () => (channelsQuery.data?.items ?? []).filter((channel) => channel.network === 'vk' && channel.status === 'active'),
    [channelsQuery.data?.items],
  );
  const selectedId = channelId || channels[0]?.id || '';

  const albumsQuery = useQuery({
    queryKey: queryKeys.tools.albums(workspaceId, selectedId),
    queryFn: () => listPhotoAlbums(selectedId),
    enabled: kind === 'photos' && Boolean(selectedId),
  });

  const filters: VkToolsScanFilters = {
    from: from ? new Date(from).toISOString() : undefined,
    to: to ? new Date(`${to}T23:59:59`).toISOString() : undefined,
    keyword: keyword.trim() || undefined,
    limit: parseLimit(limit, maxLimit),
    albumId: kind === 'photos' ? albumId : undefined,
    onlyReposts: kind === 'wall' ? onlyReposts : undefined,
    onlyWithLinks: kind === 'wall' ? onlyWithLinks : undefined,
  };

  const previewMutation = useMutation({
    mutationFn: async () => {
      if (kind === 'wall') return previewWall(selectedId, filters);
      if (kind === 'photos') return previewPhotos(selectedId, filters);
      if (kind === 'videos') return previewVideos(selectedId, filters);
      return previewMembers(selectedId, filters);
    },
    onSuccess: setPreview,
  });

  const startMutation = useMutation({
    mutationFn: async () => {
      const body = { confirm: true, confirmCount: preview?.matchedCount ?? 0, filters };
      if (kind === 'wall') return deleteWall(selectedId, body);
      if (kind === 'photos') return deletePhotos(selectedId, body);
      if (kind === 'videos') return deleteVideos(selectedId, body);
      return cleanupMembers(selectedId, body);
    },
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

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  return (
    <div className="mx-auto max-w-2xl space-y-4" data-testid={`tools-${kind}-page`}>
      <div>
        <h1 className="text-2xl font-semibold">{copy.title}</h1>
        <p className="mt-1 text-sm text-muted-foreground">{copy.description}</p>
      </div>
      {channels.length === 0 ? (
        <EmptyState title="Нет сообществ VK" description="Подключите сообщество в разделе Группы." />
      ) : (
        <>
          <VkChannelSelect channels={channels} value={selectedId} onChange={setChannelId} />
          {kind === 'photos' ? (
            <label className="block space-y-1 text-sm">
              <span className="font-medium">Альбом</span>
              <select
                className="h-9 w-full rounded-md border border-border bg-background px-2"
                value={albumId}
                onChange={(event) => setAlbumId(event.target.value)}
                data-testid="tools-album-select"
              >
                {(albumsQuery.data?.items ?? [{ id: 'wall', title: 'Фотографии со стены' }]).map((album) => (
                  <option key={album.id} value={album.id}>
                    {album.title}
                  </option>
                ))}
              </select>
            </label>
          ) : null}
          {kind !== 'members' ? (
            <div className="grid gap-3 md:grid-cols-2">
              <label className="space-y-1 text-sm">
                <span className="font-medium">С даты</span>
                <Input type="date" value={from} onChange={(event) => setFrom(event.target.value)} />
              </label>
              <label className="space-y-1 text-sm">
                <span className="font-medium">По дату</span>
                <Input type="date" value={to} onChange={(event) => setTo(event.target.value)} />
              </label>
            </div>
          ) : null}
          {kind === 'wall' || kind === 'videos' ? (
            <label className="block space-y-1 text-sm">
              <span className="font-medium">Ключевое слово</span>
              <Input value={keyword} onChange={(event) => setKeyword(event.target.value)} data-testid="tools-keyword" />
            </label>
          ) : null}
          <label className="block space-y-1 text-sm">
            <span className="font-medium">Лимит</span>
            <Input
              type="number"
              min={1}
              max={maxLimit}
              value={limit}
              onChange={(event) => setLimit(clampLimitInput(event.target.value, maxLimit))}
              placeholder={`До ${maxLimit}`}
              data-testid="tools-limit"
            />
            <span className="text-xs text-muted-foreground" data-testid="tools-limit-hint">
              {vkLimitHint(maxLimit)} Если поле пустое, за запуск берётся не больше {maxLimit}.
            </span>
          </label>
          {kind === 'wall' ? (
            <div className="space-y-2 text-sm">
              <label className="flex items-center gap-2">
                <input
                  type="checkbox"
                  checked={onlyReposts}
                  onChange={(event) => setOnlyReposts(event.target.checked)}
                />
                Только репосты
              </label>
              <label className="flex items-center gap-2">
                <input
                  type="checkbox"
                  checked={onlyWithLinks}
                  onChange={(event) => setOnlyWithLinks(event.target.checked)}
                />
                Только со ссылками
              </label>
            </div>
          ) : null}
          <div className="flex gap-2">
            <Button
              type="button"
              variant="outline"
              data-testid="tools-preview"
              disabled={!selectedId || previewMutation.isPending}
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
        description={`Будет удалено объектов: ${preview?.matchedCount ?? 0}. Действие необратимо.`}
        confirmLabel={copy.confirm}
        cancelLabel="Отмена"
        confirmTestId="tools-confirm-delete"
        busy={startMutation.isPending}
        onConfirm={() => startMutation.mutate()}
      />
    </div>
  );
}
