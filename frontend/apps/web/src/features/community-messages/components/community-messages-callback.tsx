'use client';

import { EmptyState } from '@posts/ui';
import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState } from 'react';
import { useTranslations } from 'next-intl';

import { getErrorMessage } from '@/shared/lib/errors';

import { finishCommunityMessagesOauth } from '../api/community-messages-api';
import { markCommunityMessagesOauthBatchReturned } from '../lib/oauth-batch';
import {
  clearCommunityMessagesOauthSession,
  oauthCallbackAccessTokens,
  resolveCommunityMessagesOauthCallback,
} from '../lib/oauth-session';

type Props = {
  workspaceId: string;
};

export function CommunityMessagesCallback({ workspaceId }: Props) {
  const t = useTranslations('communityMessages');
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  const resolvedRef = useRef<ReturnType<typeof resolveCommunityMessagesOauthCallback> | null>(null);

  useEffect(() => {
    if (started.current) {
      return;
    }
    started.current = true;
    const resolved = resolvedRef.current ?? resolveCommunityMessagesOauthCallback();
    resolvedRef.current = resolved;
    const resolvedWorkspace = workspaceId || resolved.session?.workspaceId || '';
    if (resolved.error) {
      setError(resolved.errorDescription || resolved.error);
      return;
    }
    if (resolved.stateMismatch) {
      setError(t('oauthStateMismatch'));
      return;
    }
    if (!resolved.accessToken || !resolved.state || !resolvedWorkspace) {
      setError(t('oauthMissing'));
      return;
    }
    const accessTokens = oauthCallbackAccessTokens(resolved);
    finishCommunityMessagesOauth(resolvedWorkspace, {
      accessToken: resolved.accessToken,
      accessTokens,
      state: resolved.state,
    })
      .then(() => {
        clearCommunityMessagesOauthSession();
        markCommunityMessagesOauthBatchReturned();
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
