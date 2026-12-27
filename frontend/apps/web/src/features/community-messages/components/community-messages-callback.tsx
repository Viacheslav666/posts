'use client';

import { EmptyState } from '@posts/ui';
import { useRouter } from 'next/navigation';
import { useEffect, useState } from 'react';
import { useTranslations } from 'next-intl';

import { getErrorMessage } from '@/shared/lib/errors';

import { finishCommunityMessagesOauth } from '../api/community-messages-api';
import {
  clearCommunityMessagesOauthSession,
  readCommunityMessagesOauthSession,
  readImplicitOauthParams,
} from '../lib/oauth-session';

type Props = {
  workspaceId: string;
};

export function CommunityMessagesCallback({ workspaceId }: Props) {
  const t = useTranslations('communityMessages');
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const { accessToken, state } = readImplicitOauthParams();
    const session = readCommunityMessagesOauthSession();
    const resolvedWorkspace = workspaceId || session?.workspaceId || '';
    if (!accessToken || !state || !resolvedWorkspace) {
      setError(t('oauthMissing'));
      return;
    }
    finishCommunityMessagesOauth(resolvedWorkspace, { accessToken, state })
      .then(() => {
        clearCommunityMessagesOauthSession();
        router.replace(`/app/${resolvedWorkspace}/messages`);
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
