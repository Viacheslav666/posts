'use client';

import type { Post } from '@posts/api-client';
import { Button, EmptyState, Skeleton } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { Clapperboard, Plus } from 'lucide-react';
import Link from 'next/link';
import { useTranslations } from 'next-intl';

import { getMedia } from '@/features/media/api/media-api';
import { listPosts } from '@/features/posts/api/posts-api';
import { POST_STATUS_LABELS_RU } from '@/features/posts/model/status-labels';
import type { PostStatus } from '@/features/posts/model/status';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

type ClipsListPageProps = {
  workspaceId: string;
};

async function postHasClip(post: Post): Promise<boolean> {
  const mediaIds = post.baseContent?.mediaIds ?? [];
  if (mediaIds.length === 0) {
    return false;
  }
  const assets = await Promise.all(
    mediaIds.slice(0, 4).map(async (id) => {
      try {
        return await getMedia(id);
      } catch {
        return null;
      }
    }),
  );
  return assets.some((asset) => asset?.kind === 'clip');
}

export function ClipsListPage({ workspaceId }: ClipsListPageProps) {
  const t = useTranslations('clips');
  const canView = useCan('posts.view', workspaceId);
  const canSchedule = useCan('posts.schedule', workspaceId);

  const clipsQuery = useQuery({
    queryKey: [...queryKeys.posts.all(workspaceId), 'clips'],
    enabled: canView,
    queryFn: async () => {
      const page = await listPosts({
        workspaceId,
        contentKind: 'post',
        limit: 50,
        sort: 'scheduledAt_desc',
      });
      const items = page.items ?? [];
      const flags = await Promise.all(items.map((post) => postHasClip(post)));
      return items.filter((_, index) => flags[index]);
    },
  });

  if (!canView) {
    return <EmptyState title={t('forbiddenTitle')} description={t('forbiddenBody')} />;
  }

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-5" data-testid="clips-list-page">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        {canSchedule ? (
          <Button asChild>
            <Link href={`/app/${workspaceId}/clips/batch`} data-testid="clips-batch">
              <Plus aria-hidden />
              {t('batchCta')}
            </Link>
          </Button>
        ) : null}
      </header>

      {clipsQuery.isLoading ? (
        <Skeleton className="h-40 w-full" />
      ) : (clipsQuery.data?.length ?? 0) === 0 ? (
        <EmptyState
          icon={<Clapperboard className="h-6 w-6" aria-hidden />}
          title={t('emptyTitle')}
          description={t('emptyBody')}
          action={
            canSchedule ? (
              <Button asChild>
                <Link href={`/app/${workspaceId}/clips/batch`}>{t('batchCta')}</Link>
              </Button>
            ) : null
          }
        />
      ) : (
        <ul className="space-y-2" data-testid="clips-list">
          {clipsQuery.data!.map((post) => (
            <li key={post.id} className="rounded-lg border border-border px-4 py-3">
              <Link href={`/app/${workspaceId}/posts/${post.id}`} className="font-medium hover:underline">
                {post.title || t('untitled')}
              </Link>
              <p className="text-sm text-muted-foreground">
                {post.status ? POST_STATUS_LABELS_RU[post.status as PostStatus] ?? post.status : ''}
              </p>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
