'use client';

import type { ChannelSet } from '@posts/api-client';
import { Button, ConfirmActionDialog, EmptyState, Skeleton, toast } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { FolderKanban, Pencil, Trash2 } from 'lucide-react';
import Link from 'next/link';
import { useState } from 'react';
import { useTranslations } from 'next-intl';

import {
  createChannelSet,
  deleteChannelSet,
  listChannelSets,
  listChannels,
  updateChannelSet,
} from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import { pagesCountLabel, setsCountLabel } from '../model/batch-schedule';
import { PageCollectionEditorDialog } from './page-collection-editor-dialog';

type PageCollectionsPageProps = {
  workspaceId: string;
};

export function PageCollectionsPage({ workspaceId }: PageCollectionsPageProps) {
  const t = useTranslations('posts.collections');
  const queryClient = useQueryClient();
  const canView = useCan('channel_sets.view', workspaceId);
  const canManage = useCan('channel_sets.manage', workspaceId);
  const canSchedule = useCan('posts.schedule', workspaceId);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<ChannelSet | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<ChannelSet | null>(null);

  const setsQuery = useQuery({
    queryKey: queryKeys.channels.sets(workspaceId),
    queryFn: () => listChannelSets(workspaceId),
    enabled: canView,
  });
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });

  const invalidate = async () => {
    await queryClient.invalidateQueries({ queryKey: queryKeys.channels.sets(workspaceId) });
  };

  const saveMutation = useMutation({
    mutationFn: async (input: { name: string; channelIds: string[] }) => {
      if (editing?.id) {
        return updateChannelSet(editing.id, input);
      }
      return createChannelSet(workspaceId, input);
    },
    onSuccess: async () => {
      setEditorOpen(false);
      setEditing(null);
      await invalidate();
      toast({ title: editing ? t('updatedTitle') : t('createdTitle') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  const deleteMutation = useMutation({
    mutationFn: (setId: string) => deleteChannelSet(setId),
    onSuccess: async () => {
      setDeleteTarget(null);
      await invalidate();
      toast({ title: t('deletedTitle') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  if (!canView) {
    return (
      <EmptyState title={t('forbiddenTitle')} description={t('forbiddenBody')} />
    );
  }

  if (setsQuery.isLoading || channelsQuery.isLoading) {
    return (
      <div className="space-y-4" data-testid="page-collections-loading">
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  const sets = setsQuery.data?.items ?? [];
  const channels = channelsQuery.data?.items ?? [];

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-6" data-testid="page-collections-page">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">
            {t('title', { countLabel: setsCountLabel(sets.length) })}
          </h1>
          <p className="text-sm text-muted-foreground">{t('subtitle')}</p>
        </div>
        {canManage ? (
          <Button
            type="button"
            data-testid="page-collection-create"
            onClick={() => {
              setEditing(null);
              setEditorOpen(true);
            }}
          >
            {t('create')}
          </Button>
        ) : null}
      </header>

      <div className="grid gap-6 lg:grid-cols-[16rem_minmax(0,1fr)]">
        <aside className="space-y-3">
          <div className="flex flex-col gap-2">
            {canSchedule ? (
              <Button asChild variant="outline" className="justify-start">
                <Link href={`/app/${workspaceId}/posts/new`}>{t('schedulePost')}</Link>
              </Button>
            ) : null}
            <Button asChild variant="outline" className="justify-start">
              <Link href={`/app/${workspaceId}/posts/batch/images`}>{t('batchImages')}</Link>
            </Button>
            <Button asChild variant="outline" className="justify-start">
              <Link href={`/app/${workspaceId}/posts/batch/videos`}>{t('batchVideos')}</Link>
            </Button>
            <Button asChild variant="outline" className="justify-start">
              <Link href={`/app/${workspaceId}/clips/batch`}>{t('batchClips')}</Link>
            </Button>
            <Button asChild variant="ghost" className="justify-start">
              <Link href={`/app/${workspaceId}/channels`}>{t('backToCommunities')}</Link>
            </Button>
          </div>
          <div className="rounded-lg border border-border bg-muted/30 p-4">
            <p className="text-sm font-medium">{t('infoTitle')}</p>
            <p className="mt-2 text-sm text-muted-foreground">{t('infoBody')}</p>
          </div>
        </aside>

        {sets.length === 0 ? (
          <EmptyState
            icon={<FolderKanban className="h-6 w-6" aria-hidden />}
            title={t('emptyTitle')}
            description={t('emptyBody')}
          />
        ) : (
          <ul className="grid gap-3 sm:grid-cols-2" data-testid="page-collections-grid">
            {sets.map((set) => (
              <li key={set.id}>
                <article className="flex h-full flex-col justify-between gap-3 rounded-lg border border-border bg-card p-4">
                  <button
                    type="button"
                    className="min-w-0 text-left"
                    data-testid={`page-collection-${set.id}`}
                    onClick={() => {
                      if (!canManage) {
                        return;
                      }
                      setEditing(set);
                      setEditorOpen(true);
                    }}
                  >
                    <p className="truncate font-medium">{set.name}</p>
                    <p className="text-sm text-muted-foreground">
                      {pagesCountLabel((set.channelIds ?? []).length)}
                    </p>
                  </button>
                  {canManage ? (
                    <div className="flex justify-end gap-1">
                      <Button
                        type="button"
                        size="sm"
                        variant="ghost"
                        aria-label={t('edit')}
                        data-testid={`page-collection-edit-${set.id}`}
                        onClick={() => {
                          setEditing(set);
                          setEditorOpen(true);
                        }}
                      >
                        <Pencil className="h-4 w-4" aria-hidden />
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="ghost"
                        aria-label={t('delete')}
                        data-testid={`page-collection-delete-${set.id}`}
                        onClick={() => setDeleteTarget(set)}
                      >
                        <Trash2 className="h-4 w-4" aria-hidden />
                      </Button>
                    </div>
                  ) : null}
                </article>
              </li>
            ))}
          </ul>
        )}
      </div>

      <PageCollectionEditorDialog
        open={editorOpen}
        onOpenChange={(open) => {
          setEditorOpen(open);
          if (!open) {
            setEditing(null);
          }
        }}
        channels={channels}
        initial={editing}
        busy={saveMutation.isPending}
        onSave={(input) => saveMutation.mutate(input)}
        labels={{
          createTitle: t('createTitle'),
          editTitle: t('editTitle'),
          description: t('editorDescription'),
          nameLabel: t('nameLabel'),
          namePlaceholder: t('namePlaceholder'),
          searchPlaceholder: t('searchPlaceholder'),
          selected: t('selected'),
          empty: t('searchEmpty'),
          save: t('save'),
          cancel: t('cancel'),
          limit: t('limit'),
        }}
      />

      <ConfirmActionDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) {
            setDeleteTarget(null);
          }
        }}
        title={t('deleteTitle')}
        description={t('deleteBody', { name: deleteTarget?.name ?? '' })}
        confirmLabel={t('delete')}
        cancelLabel={t('cancel')}
        busy={deleteMutation.isPending}
        onConfirm={() => {
          if (deleteTarget?.id) {
            deleteMutation.mutate(deleteTarget.id);
          }
        }}
      />
    </div>
  );
}
