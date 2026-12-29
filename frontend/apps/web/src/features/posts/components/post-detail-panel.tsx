'use client';

import { useEffect, useState } from 'react';
import { AdLabel } from './ad-label';
import type { Post, Publication } from '@posts/api-client';
import {
  AdMarkingSlot,
  Button,
  EmptyState,
  NetworkIcon,
  PostStatusBadge,
  Skeleton,
  toast,
  type SocialNetwork,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ExternalLink, RotateCcw } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { format } from 'date-fns';
import { useReducer } from 'react';
import { ru } from 'date-fns/locale';

import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { usePublicationUpdates } from '@/shared/ws/use-publication-updates';

import {
  getPost,
  listPostPublications,
  retryPublication,
} from '../api/posts-api';
import { isRetryablePublication } from '../model/status';
import { useWorkspaceChannels } from '@/features/channels/hooks/use-workspace-channels';
import { PostDetailMedia } from './post-detail-media';
import { PostOrdActions } from './post-ord-actions';
import { ScheduledPostActions } from './scheduled-post-actions';

type PostDetailPanelProps = {
  workspaceId: string;
  postId: string;
};

function networkIcon(network?: string): SocialNetwork {
  if (network === 'tg' || network === 'telegram') return 'telegram';
  if (network === 'ok' || network === 'max' || network === 'rutube') return network;
  return 'vk';
}

const mediaFailureMessages: Readonly<Record<string, string>> = {
  media_storage_unconfigured: 'Хранилище недоступно. Пост сохранён.',
  media_storage_forbidden: 'Сервис не смог прочитать вложение. Обратитесь в поддержку.',
  media_object_missing: 'Файл не найден. Загрузите вложение заново.',
  media_integrity_failed: 'Не удалось проверить файл. Загрузите его заново.',
  media_size_limit: 'Вложение или альбом слишком велик для отправки. Пост сохранён.',
  media_read_retryable: 'Временно не удалось получить файл.',
  media_upload_rejected: 'Соцсеть не приняла вложение. Пост сохранён.',
  'vk_denied:photos.upload': 'ВКонтакте не принял фотографию. Пост сохранён.',
};

export function PostDetailPanel({ workspaceId, postId }: PostDetailPanelProps) {
  const t = useTranslations('posts');
  const queryClient = useQueryClient();
  const canRetry = useCan('posts.retry_publish', workspaceId);
  const { channels } = useWorkspaceChannels(workspaceId);
  const [selectedGroup, setSelectedGroup] = useState<string | null>(null);
  useEffect(() => setSelectedGroup(new URLSearchParams(window.location.search).get('channelId')), [postId]);
  const channelName = (channelId?: string) =>
    channels.find((channel) => channel.id === channelId)?.name ?? channelId ?? '';

  usePublicationUpdates({ workspaceId, postId, enabled: true });

  const postQuery = useQuery({
    queryKey: queryKeys.posts.detail(workspaceId, postId),
    queryFn: () => getPost(postId),
  });

  const [pagination, goToPage] = useReducer(
    (_: { postId: string; index: number }, index: number) => ({ postId, index }),
    { postId, index: 0 },
  );
  const pubsQuery = useQuery({
    queryKey: queryKeys.publications.byPost(workspaceId, postId),
    queryFn: async () => {
      let page = await listPostPublications(postId);
      const items = [...(page.items ?? [])];
      const seen = new Set<string>();
      while (page.hasMore && page.nextCursor) {
        if (seen.has(page.nextCursor)) throw new Error('Не удалось получить все результаты');
        seen.add(page.nextCursor);
        page = await listPostPublications(postId, page.nextCursor);
        items.push(...(page.items ?? []));
      }
      const needsAction = (pub: Publication) => isRetryablePublication(pub.state) || pub.state === 'waiting_for_channel' || pub.state === 'waiting_permissions';
      items.sort((a, b) => Number(needsAction(b)) - Number(needsAction(a)));
      return { ...page, items };
    },
  });

  const retryMutation = useMutation({
    mutationFn: (publicationId: string) => retryPublication(publicationId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({
        queryKey: queryKeys.publications.byPost(workspaceId, postId),
      });
      await queryClient.invalidateQueries({
        queryKey: queryKeys.posts.detail(workspaceId, postId),
      });
      toast({ title: t('detail.retrySuccess') });
    },
    onError: (error: Error) => {
      toast({
        title: t('detail.retryError'),
        description: error.message,
        variant: 'destructive',
      });
    },
  });

  if (postQuery.isLoading || pubsQuery.isLoading) {
    return (
      <div className="space-y-3" data-testid="post-detail-loading">
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-24 w-full" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  const post = postQuery.data;
  if (!post) {
    return (
      <EmptyState title={t('detail.notFoundTitle')} description={t('detail.notFoundBody')} />
    );
  }

  const publications = pubsQuery.data?.items ?? [];
  const pageSize = 50;
  const pageCount = Math.ceil(publications.length / pageSize);
  const pageIndex = pagination.postId === postId ? Math.max(0, Math.min(pagination.index, pageCount - 1)) : 0;
  const adMarking = readAdMarking(post);

  return (
    <div className="space-y-6" data-testid="post-detail-panel">
      <header className="space-y-2">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="text-xl font-semibold tracking-tight">
            {post.title || t('untitled')}
          </h2>
          <AdLabel ad={post.ad} />
          <PostStatusBadge
            status={post.status ?? 'draft'}
            label={t(`status.${post.status ?? 'draft'}`)}
          />
        </div>
        {post.scheduledAt ? (
          <p className="text-sm text-muted-foreground">
            {t('detail.scheduledAt', {
              value: format(new Date(post.scheduledAt), 'd MMM yyyy, HH:mm', { locale: ru }),
            })}
          </p>
        ) : null}
        {post.baseContent?.text ? (
          <p className="max-w-prose whitespace-pre-wrap text-sm text-foreground/90">
            {post.baseContent.text}
          </p>
        ) : null}
        <PostDetailMedia workspaceId={workspaceId} post={post} />
        <AdMarkingSlot
          enabled={adMarking.enabled}
          erid={adMarking.erid}
          advertiserName={adMarking.advertiserName}
        />
        <div className="flex flex-wrap items-start gap-2">
          <ScheduledPostActions workspaceId={workspaceId} post={post} />
          <PostOrdActions workspaceId={workspaceId} post={post} />
        </div>
      </header>

      <section aria-labelledby="publications-heading" className="space-y-3">
        <h3 id="publications-heading" className="text-sm font-semibold uppercase tracking-wide text-muted-foreground">
          {t('detail.publications')}
        </h3>
        {post.sourceType === 'grabber' && publications.length > 1 && (
          <p role="status">
            Опубликовано в {publications.filter((pub) => pub.state === 'succeeded').length} из{' '}
            {publications.length} групп
          </p>
        )}
        {publications.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t('detail.noPublications')}</p>
        ) : (
          <ul className="divide-y divide-border rounded-md border border-border">
            {publications.slice(pageIndex * pageSize, (pageIndex + 1) * pageSize).map((pub) => (
              <PublicationRow
                key={pub.id}
                publication={pub}
                canRetry={canRetry}
                busy={retryMutation.isPending}
                onRetry={() => pub.id && retryMutation.mutate(pub.id)}
                labels={{
                  attempts: t('detail.attempts', { count: pub.attempts ?? 0 }),
                  retry: t('detail.retry'),
                  openRemote: t('detail.openRemote'),
                  error: mediaFailureMessages[pub.errorCode ?? ''] ?? pub.errorMessage,
                  channel: (pub.channelId === selectedGroup ? 'Выбранная группа · ' : '') + channelName(pub.channelId),
                  recommendation: mediaFailureMessages[pub.errorCode ?? '']
                    ? undefined
                    : pub.recommendation,
                  providerMethod: pub.providerMethod,
                }}
                stateLabel={t(`publicationState.${pub.state ?? 'pending'}`)}
              />
            ))}
          </ul>
        )}
        {pageCount > 1 && (
          <nav aria-label="Страницы результатов" className="flex items-center justify-between gap-2">
            <Button size="sm" disabled={pageIndex === 0} onClick={() => goToPage(pageIndex - 1)}>Назад</Button>
            <span>{pageIndex + 1} из {pageCount}</span>
            <Button size="sm" disabled={pageIndex + 1 === pageCount} onClick={() => goToPage(pageIndex + 1)}>Далее</Button>
          </nav>
        )}
      </section>
    </div>
  );
}

type PublicationRowProps = {
  publication: Publication;
  canRetry: boolean;
  busy?: boolean;
  onRetry: () => void;
  stateLabel: string;
  labels: {
    attempts: string;
    retry: string;
    openRemote: string;
    error?: string;
    channel?: string;
    recommendation?: string;
    providerMethod?: string;
  };
};

function PublicationRow({
  publication,
  canRetry,
  busy,
  onRetry,
  stateLabel,
  labels,
}: PublicationRowProps) {
  return (
    <li
      className="flex flex-wrap items-start gap-3 px-3 py-3"
      data-testid="publication-row"
      data-publication-state={publication.state}
    >
      <NetworkIcon network={networkIcon(publication.network)} className="mt-0.5 h-5 w-5" />
      <div className="min-w-0 flex-1 space-y-1">
        <div className="flex flex-wrap items-center gap-2">
          <PostStatusBadge status={publication.state ?? 'pending'} label={stateLabel} />
          <span className="text-xs text-muted-foreground">{labels.attempts}</span>
        </div>
        {labels.channel ? (
          <p className="text-sm">{labels.channel}</p>
        ) : null}
        {labels.error ? (
          <p className="text-sm text-destructive" role="alert">
            {labels.error}
            {publication.errorCode ? ` (${publication.errorCode})` : ''}
            {labels.providerMethod ? `, ${labels.providerMethod}` : ''}
          </p>
        ) : null}
        {labels.recommendation ? (
          <p className="text-sm text-muted-foreground">{labels.recommendation}</p>
        ) : null}
        {publication.remoteUrl ? (
          <a
            href={publication.remoteUrl}
            target="_blank"
            rel="noreferrer"
            className="inline-flex items-center gap-1 text-sm text-primary underline-offset-2 hover:underline"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden />
            {labels.openRemote}
          </a>
        ) : null}
      </div>
      {canRetry && publication.errorCode !== 'grabber_media_incomplete' && isRetryablePublication(publication.state) ? (
        <Button
          type="button"
          size="sm"
          variant="secondary"
          disabled={busy}
          onClick={onRetry}
          data-testid="publication-retry"
        >
          <RotateCcw className="h-4 w-4" aria-hidden />
          {labels.retry}
        </Button>
      ) : null}
    </li>
  );
}

function readAdMarking(post: Post): {
  enabled: boolean;
  erid?: string;
  advertiserName?: string;
} {
  if (post.adMarking) {
    return {
      enabled: Boolean(post.adMarking.enabled || post.ad),
      erid: post.adMarking.erid,
      advertiserName: post.adMarking.advertiserName,
    };
  }
  return { enabled: Boolean(post.ad) };
}
