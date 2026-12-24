'use client';

import type { Post } from '@posts/api-client';
import { Button, ConfirmActionDialog, Input, toast } from '@posts/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useTranslations } from 'next-intl';
import { useState } from 'react';

import { fromLocalInputValue, toLocalInputValue } from '@/features/editor/lib/datetime-local';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { deletePost, publishPostNow, schedulePost } from '../api/posts-api';

type ScheduledPostActionsProps = {
  workspaceId: string;
  post: Post;
};

export function ScheduledPostActions({ workspaceId, post }: ScheduledPostActionsProps) {
  const t = useTranslations('posts.detail');
  const router = useRouter();
  const queryClient = useQueryClient();
  const canSchedule = useCan('posts.schedule', workspaceId);
  const canUpdate = useCan('posts.update', workspaceId);
  const canDelete = useCan('posts.delete', workspaceId);
  const [publishOpen, setPublishOpen] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [rescheduleOpen, setRescheduleOpen] = useState(false);
  const [nextAt, setNextAt] = useState(post.scheduledAt ?? '');

  const invalidate = async () => {
    if (!post.id) return;
    await queryClient.invalidateQueries({ queryKey: queryKeys.posts.detail(workspaceId, post.id) });
    await queryClient.invalidateQueries({ queryKey: queryKeys.posts.all(workspaceId) });
    await queryClient.invalidateQueries({
      queryKey: queryKeys.publications.byPost(workspaceId, post.id),
    });
  };

  const publishMutation = useMutation({
    mutationFn: () => {
      if (!post.id) {
        throw new Error('postId is required');
      }
      return publishPostNow(post.id, { version: post.version ?? 1 });
    },
    onSuccess: async () => {
      setPublishOpen(false);
      await invalidate();
      toast({ title: t('publishNowSuccess') });
    },
    onError: (error: Error) => {
      toast({ title: t('publishNowError'), description: error.message, variant: 'destructive' });
    },
  });

  const deleteMutation = useMutation({
    mutationFn: () => deletePost(post.id ?? ''),
    onSuccess: async () => {
      setDeleteOpen(false);
      toast({ title: t('deleteSuccess') });
      router.push(`/app/${workspaceId}/posts`);
    },
    onError: (error: Error) => {
      toast({ title: t('deleteError'), description: error.message, variant: 'destructive' });
    },
  });

  const rescheduleMutation = useMutation({
    mutationFn: () =>
      schedulePost(post.id ?? '', {
        scheduledAt: nextAt,
        version: post.version ?? 1,
        timezone: post.timezone,
      }),
    onSuccess: async () => {
      setRescheduleOpen(false);
      await invalidate();
      toast({ title: t('rescheduleSuccess') });
    },
    onError: (error: Error) => {
      toast({ title: t('rescheduleError'), description: error.message, variant: 'destructive' });
    },
  });

  if (post.status !== 'scheduled') {
    return null;
  }

  return (
    <div className="flex flex-wrap gap-2" data-testid="scheduled-post-actions">
      {canSchedule ? (
        <Button
          type="button"
          data-testid="scheduled-publish-now"
          onClick={() => setPublishOpen(true)}
        >
          {t('publishNow')}
        </Button>
      ) : null}
      {canUpdate ? (
        <Button type="button" variant="secondary" asChild data-testid="scheduled-edit">
          <Link href={`/app/${workspaceId}/posts/${post.id}/edit`}>{t('edit')}</Link>
        </Button>
      ) : null}
      {canSchedule ? (
        <Button
          type="button"
          variant="outline"
          data-testid="scheduled-reschedule"
          onClick={() => {
            setNextAt(post.scheduledAt ?? '');
            setRescheduleOpen(true);
          }}
        >
          {t('reschedule')}
        </Button>
      ) : null}
      {canDelete ? (
        <Button
          type="button"
          variant="destructive"
          data-testid="scheduled-delete"
          onClick={() => setDeleteOpen(true)}
        >
          {t('delete')}
        </Button>
      ) : null}

      <ConfirmActionDialog
        open={publishOpen}
        onOpenChange={setPublishOpen}
        title={t('publishNowTitle')}
        description={t('publishNowBody')}
        confirmLabel={t('publishNowConfirm')}
        cancelLabel={t('cancel')}
        destructive={false}
        busy={publishMutation.isPending}
        testId="scheduled-publish-dialog"
        confirmTestId="scheduled-publish-confirm"
        onConfirm={() => publishMutation.mutate()}
      />
      <ConfirmActionDialog
        open={deleteOpen}
        onOpenChange={setDeleteOpen}
        title={t('deleteTitle')}
        description={t('deleteBody')}
        confirmLabel={t('deleteConfirm')}
        cancelLabel={t('cancel')}
        busy={deleteMutation.isPending}
        testId="scheduled-delete-dialog"
        confirmTestId="scheduled-delete-confirm"
        onConfirm={() => deleteMutation.mutate()}
      />
      <ConfirmActionDialog
        open={rescheduleOpen}
        onOpenChange={setRescheduleOpen}
        title={t('rescheduleTitle')}
        description={
          <label className="flex flex-col gap-2 text-sm">
            <span>{t('rescheduleBody')}</span>
            <Input
              type="datetime-local"
              aria-label={t('scheduledAtInput')}
              value={toLocalInputValue(nextAt)}
              onChange={(event) => setNextAt(fromLocalInputValue(event.target.value))}
            />
          </label>
        }
        confirmLabel={t('rescheduleConfirm')}
        cancelLabel={t('cancel')}
        destructive={false}
        busy={rescheduleMutation.isPending}
        testId="scheduled-reschedule-dialog"
        confirmTestId="scheduled-reschedule-confirm"
        onConfirm={() => rescheduleMutation.mutate()}
      />
    </div>
  );
}
