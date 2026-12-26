'use client';

import type { Channel } from '@posts/api-client';
import { Button, EmptyState, FileDropzone, Input, Progress, toast } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import Link from 'next/link';
import { useMemo, useState } from 'react';
import { useTranslations } from 'next-intl';

import { listChannelSets, listChannels } from '@/features/channels/api/channels-api';
import { defaultScheduledAt } from '@/features/editor/model/defaults';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import { createScheduledBatch } from '../lib/create-scheduled-batch';
import { uploadBatchFiles, type BatchUploadItem } from '../lib/upload-batch-files';
import {
  BATCH_CHANNEL_LIMIT,
  chunkItems,
  MAX_IMAGES_PER_POST,
  resolveStepMinutes,
  type IntervalPreset,
} from '../model/batch-schedule';
import { CommunitySetPicker } from './community-set-picker';

export type BatchUploadKind = 'images' | 'videos' | 'clips';

type BatchUploadPageProps = {
  workspaceId: string;
  kind: BatchUploadKind;
};

function isImageFile(file: File): boolean {
  return file.type.startsWith('image/') || /\.(jpe?g|png|webp|gif|heic|heif)$/i.test(file.name);
}

function isVideoFile(file: File): boolean {
  return file.type.startsWith('video/') || /\.(mp4|mov|m4v)$/i.test(file.name);
}

function toLocalInputValue(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function BatchUploadPage({ workspaceId, kind }: BatchUploadPageProps) {
  const t = useTranslations(kind === 'clips' ? 'clips.batch' : `posts.batchUpload.${kind}`);
  const shared = useTranslations('posts.batchUpload');
  const canBulk = useCan('posts.bulk', workspaceId);
  const canSchedule = useCan('posts.schedule', workspaceId);
  const canUpload = useCan('media.manage', workspaceId);
  const canViewMedia = useCan('media.view', workspaceId);
  const canSets = useCan('channel_sets.view', workspaceId);

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
  });
  const setsQuery = useQuery({
    queryKey: queryKeys.channels.sets(workspaceId),
    queryFn: () => listChannelSets(workspaceId),
    enabled: canSets,
  });

  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [uploads, setUploads] = useState<BatchUploadItem[]>([]);
  const [text, setText] = useState('');
  const [scheduledAt, setScheduledAt] = useState(defaultScheduledAt());
  const [preset, setPreset] = useState<IntervalPreset>('30');
  const [customMinutes, setCustomMinutes] = useState(45);
  const [groupSize, setGroupSize] = useState(1);
  const [busy, setBusy] = useState(false);
  const [createProgress, setCreateProgress] = useState({ done: 0, total: 0 });

  const channels: Channel[] = channelsQuery.data?.items ?? [];
  const readyMediaIds = uploads.filter((item) => item.status === 'ready' && item.mediaId).map((item) => item.mediaId!);
  const uploadRatio =
    uploads.length === 0
      ? 0
      : uploads.reduce((sum, item) => sum + item.progress, 0) / uploads.length;

  const groups = useMemo(() => {
    if (kind !== 'images') {
      return readyMediaIds.map((id) => [id]);
    }
    return chunkItems(readyMediaIds, Math.min(MAX_IMAGES_PER_POST, Math.max(1, groupSize)));
  }, [groupSize, kind, readyMediaIds]);

  if (!canBulk || !canSchedule || !canUpload || !canViewMedia) {
    return (
      <EmptyState
        title={shared('forbiddenTitle')}
        description={shared('forbiddenBody')}
        action={
          <Button asChild variant="outline">
            <Link href={kind === 'clips' ? `/app/${workspaceId}/clips` : `/app/${workspaceId}/posts`}>
              {shared('back')}
            </Link>
          </Button>
        }
      />
    );
  }

  const onFiles = async (files: File[]) => {
    const accept = kind === 'images' ? isImageFile : isVideoFile;
    setBusy(true);
    try {
      await uploadBatchFiles({
        workspaceId,
        files,
        preferredKind: kind === 'clips' ? 'clip' : kind === 'videos' ? 'video' : 'image',
        accept,
        onUpdate: setUploads,
      });
    } finally {
      setBusy(false);
    }
  };

  const submit = async () => {
    if (selectedIds.length === 0) {
      toast({ variant: 'destructive', title: shared('needChannels') });
      return;
    }
    if (selectedIds.length > BATCH_CHANNEL_LIMIT) {
      toast({ variant: 'destructive', title: shared('channelLimit', { max: BATCH_CHANNEL_LIMIT }) });
      return;
    }
    if (readyMediaIds.length === 0) {
      toast({ variant: 'destructive', title: shared('needMedia') });
      return;
    }
    setBusy(true);
    setCreateProgress({ done: 0, total: groups.length });
    try {
      const result = await createScheduledBatch({
        workspaceId,
        channels,
        channelIds: selectedIds,
        groups,
        text,
        scheduledAt,
        stepMinutes: resolveStepMinutes(preset, customMinutes),
        titlePrefix: t('titlePrefix'),
        onProgress: (done, total) => setCreateProgress({ done, total }),
      });
      toast({
        title: shared('successTitle'),
        description: shared('successBody', { created: result.created, failed: result.failed }),
      });
      setUploads([]);
    } catch (error) {
      toast({
        variant: 'destructive',
        title: shared('errorTitle'),
        description: getErrorMessage(error),
      });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="mx-auto flex w-full max-w-4xl flex-col gap-5" data-testid={`batch-upload-${kind}`}>
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        <Button asChild variant="outline">
          <Link href={kind === 'clips' ? `/app/${workspaceId}/clips` : `/app/${workspaceId}/posts/collections`}>
            {shared('back')}
          </Link>
        </Button>
      </header>

      <FileDropzone
        accept={kind === 'images' ? 'image/*' : 'video/mp4,video/quicktime'}
        multiple
        disabled={busy}
        label={t('dropLabel')}
        hint={t('dropHint')}
        onFiles={(files) => void onFiles(files)}
      />

      {uploads.length > 0 ? (
        <div className="space-y-2" data-testid="batch-upload-progress">
          <Progress value={Math.round(uploadRatio * 100)} />
          <ul className="space-y-1 text-sm">
            {uploads.map((item) => (
              <li key={item.localId} className="flex justify-between gap-2">
                <span className="truncate">{item.file.name}</span>
                <span className="text-muted-foreground">
                  {item.status === 'failed' ? shared('uploadFailed') : `${Math.round(item.progress * 100)}%`}
                </span>
              </li>
            ))}
          </ul>
        </div>
      ) : null}

      <CommunitySetPicker
        channels={channels}
        sets={setsQuery.data?.items ?? []}
        selectedIds={selectedIds}
        onChange={setSelectedIds}
        searchPlaceholder={shared('searchPlaceholder')}
        setsLabel={shared('setsLabel')}
        communitiesLabel={shared('communitiesLabel')}
        selectedLabel={shared('selected', { count: selectedIds.length })}
        emptyLabel={shared('searchEmpty')}
        vkOnly={kind === 'clips'}
      />

      {kind === 'images' ? (
        <fieldset className="space-y-2">
          <legend className="text-sm font-medium">{shared('modeLabel')}</legend>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="radio"
              name="image-mode"
              checked={groupSize === 1}
              onChange={() => setGroupSize(1)}
            />
            {shared('modeOne')}
          </label>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="radio"
              name="image-mode"
              checked={groupSize > 1}
              onChange={() => setGroupSize(2)}
            />
            {shared('modeGroup')}
          </label>
          {groupSize > 1 ? (
            <label className="flex max-w-xs flex-col gap-1.5 text-sm">
              <span>{shared('groupSize')}</span>
              <Input
                type="number"
                min={2}
                max={MAX_IMAGES_PER_POST}
                value={groupSize}
                onChange={(event) =>
                  setGroupSize(Math.min(MAX_IMAGES_PER_POST, Math.max(2, Number(event.target.value) || 2)))
                }
              />
            </label>
          ) : null}
        </fieldset>
      ) : null}

      <label className="flex flex-col gap-1.5 text-sm">
        <span className="font-medium">{t('caption')}</span>
        <textarea
          className="min-h-[80px] rounded-md border border-input bg-background px-3 py-2 text-sm"
          value={text}
          placeholder={t('captionPlaceholder')}
          onChange={(event) => setText(event.target.value)}
        />
      </label>

      <div className="grid gap-3 sm:grid-cols-2">
        <label className="flex flex-col gap-1.5 text-sm">
          <span className="font-medium">{shared('startAt')}</span>
          <Input
            type="datetime-local"
            value={toLocalInputValue(scheduledAt)}
            onChange={(event) =>
              setScheduledAt(event.target.value ? new Date(event.target.value).toISOString() : scheduledAt)
            }
          />
        </label>
        <label className="flex flex-col gap-1.5 text-sm">
          <span className="font-medium">{shared('interval')}</span>
          <select
            className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            value={preset}
            onChange={(event) => setPreset(event.target.value as IntervalPreset)}
            data-testid="batch-interval"
          >
            <option value="30">{shared('interval30')}</option>
            <option value="60">{shared('interval60')}</option>
            <option value="120">{shared('interval120')}</option>
            <option value="custom">{shared('intervalCustom')}</option>
          </select>
        </label>
        {preset === 'custom' ? (
          <label className="flex flex-col gap-1.5 text-sm">
            <span className="font-medium">{shared('customMinutes')}</span>
            <Input
              type="number"
              min={0}
              value={customMinutes}
              onChange={(event) => setCustomMinutes(Number(event.target.value) || 0)}
            />
          </label>
        ) : null}
      </div>

      {createProgress.total > 0 ? (
        <p className="text-sm text-muted-foreground">
          {shared('createProgress', { done: createProgress.done, total: createProgress.total })}
        </p>
      ) : null}

      <Button type="button" disabled={busy} data-testid="batch-upload-submit" onClick={() => void submit()}>
        {busy ? shared('submitting') : kind === 'clips' ? t('submit') : shared('submit')}
      </Button>
    </div>
  );
}
