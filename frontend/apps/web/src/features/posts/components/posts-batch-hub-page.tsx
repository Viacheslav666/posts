'use client';

import { Button } from '@posts/ui';
import Link from 'next/link';
import { useTranslations } from 'next-intl';

type PostsBatchHubPageProps = {
  workspaceId: string;
};

export function PostsBatchHubPage({ workspaceId }: PostsBatchHubPageProps) {
  const t = useTranslations('posts.batchHub');
  return (
    <div className="mx-auto flex w-full max-w-3xl flex-col gap-4" data-testid="posts-batch-hub">
      <header>
        <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
        <p className="text-sm text-muted-foreground">{t('description')}</p>
      </header>
      <div className="grid gap-3 sm:grid-cols-2">
        <Button asChild variant="outline" className="h-auto justify-start px-4 py-3">
          <Link href={`/app/${workspaceId}/posts/batch/images`}>{t('images')}</Link>
        </Button>
        <Button asChild variant="outline" className="h-auto justify-start px-4 py-3">
          <Link href={`/app/${workspaceId}/posts/batch/videos`}>{t('videos')}</Link>
        </Button>
        <Button asChild variant="outline" className="h-auto justify-start px-4 py-3">
          <Link href={`/app/${workspaceId}/clips/batch`}>{t('clips')}</Link>
        </Button>
        <Button asChild variant="outline" className="h-auto justify-start px-4 py-3">
          <Link href={`/app/${workspaceId}/posts/collections`}>{t('collections')}</Link>
        </Button>
      </div>
    </div>
  );
}
