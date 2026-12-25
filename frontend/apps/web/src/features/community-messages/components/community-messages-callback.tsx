'use client';

import { EmptyState } from '@posts/ui';
import { useRouter } from 'next/navigation';
import { useEffect, useState } from 'react';
import { useTranslations } from 'next-intl';

import { getErrorMessage } from '@/shared/lib/errors';

import { finishCommunityMessagesOauth } from '../api/community-messages-api';

type Props = {
  workspaceId: string;
};

function readOauthParams(): { accessToken: string | null; state: string | null } {
  if (typeof window === 'undefined') {
    return { accessToken: null, state: null };
  }
  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  const query = new URLSearchParams(window.location.search);
  return {
    accessToken: hash.get('access_token') ?? query.get('access_token'),
    state: hash.get('state') ?? query.get('state'),
  };
}

export function CommunityMessagesCallback({ workspaceId }: Props) {
  const t = useTranslations('communityMessages');
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const { accessToken, state } = readOauthParams();
    if (!accessToken || !state) {
      setError(t('oauthMissing'));
      return;
    }
    finishCommunityMessagesOauth(workspaceId, { accessToken, state })
      .then(() => {
        router.replace(`/app/${workspaceId}/messages`);
      })
      .catch((err: unknown) => {
        setError(getErrorMessage(err, t('oauthError')));
      });
  }, [router, t, workspaceId]);

  if (error) {
    return <EmptyState title={t('oauthErrorTitle')} description={error} data-testid="community-messages-oauth-error" />;
  }
  return <p data-testid="community-messages-oauth-pending">{t('oauthPending')}</p>;
}
