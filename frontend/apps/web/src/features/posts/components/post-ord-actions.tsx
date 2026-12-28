'use client';

import type { Post } from '@posts/api-client';
import { Button, toast } from '@posts/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslations } from 'next-intl';
import { useState } from 'react';

import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { updatePostOrdCreative } from '../api/posts-api';

type PostOrdActionsProps = {
  workspaceId: string;
  post: Post;
};

function postErid(post: Post): string | undefined {
  return post.adMarking?.erid?.trim() || undefined;
}

export function PostOrdActions({ workspaceId, post }: PostOrdActionsProps) {
  const t = useTranslations('posts.detail');
  const queryClient = useQueryClient();
  const canRegister = useCan('ord.register', workspaceId);
  const [menuOpen, setMenuOpen] = useState(false);
  const erid = postErid(post);

  const updateMutation = useMutation({
    mutationFn: () => {
      if (!post.id) {
        throw new Error('postId is required');
      }
      return updatePostOrdCreative(post.id);
    },
    onSuccess: async (result) => {
      setMenuOpen(false);
      if (post.id) {
        await queryClient.invalidateQueries({ queryKey: queryKeys.posts.detail(workspaceId, post.id) });
        await queryClient.invalidateQueries({ queryKey: queryKeys.posts.all(workspaceId) });
      }
      toast({
        title: t('ordUpdateSuccess'),
        description: result.erid ? `erid: ${result.erid}` : undefined,
      });
    },
    onError: (error: Error) => {
      toast({
        title: t('ordUpdateError'),
        description: error.message,
        variant: 'destructive',
      });
    },
  });

  if (!post.ad || !erid || !canRegister) {
    return null;
  }

  return (
    <div className="relative" data-testid="post-actions-menu">
      <Button
        type="button"
        variant="outline"
        aria-haspopup="menu"
        aria-expanded={menuOpen}
        data-testid="post-actions-toggle"
        onClick={() => setMenuOpen((open) => !open)}
      >
        {t('actionsMenu')}
      </Button>
      {menuOpen ? (
        <div
          role="menu"
          className="absolute z-10 mt-1 min-w-56 rounded-md border border-border bg-background p-1 shadow-md"
          data-testid="post-actions-dropdown"
        >
          <button
            type="button"
            role="menuitem"
            className="block w-full rounded-sm px-3 py-2 text-left text-sm hover:bg-muted disabled:opacity-50"
            data-testid="post-ord-update-creative"
            disabled={updateMutation.isPending}
            onClick={() => updateMutation.mutate()}
          >
            {updateMutation.isPending ? t('ordUpdatePending') : t('ordUpdateCreative')}
          </button>
        </div>
      ) : null}
    </div>
  );
}
