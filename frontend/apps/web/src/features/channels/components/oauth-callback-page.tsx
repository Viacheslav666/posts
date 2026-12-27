'use client';

import type { ChannelPage } from '@posts/api-client';
import { Button, EmptyState, Skeleton } from '@posts/ui';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { CheckCircle2, XCircle } from 'lucide-react';
import Link from 'next/link';
import { useRouter, useSearchParams } from 'next/navigation';
import { useEffect, useRef } from 'react';
import { useTranslations } from 'next-intl';

import { finishCommunityMessagesOauth } from '@/features/community-messages/api/community-messages-api';
import { markCommunityMessagesOauthBatchReturned } from '@/features/community-messages/lib/oauth-batch';
import {
  clearCommunityMessagesOauthSession,
  isCommunityMessagesOauthCallback,
  oauthCallbackAccessTokens,
  resolveCommunityMessagesOauthCallback,
} from '@/features/community-messages/lib/oauth-session';
import { queryKeys } from '@/shared/api-client';
import {
  getErrorMessage,
  isPlanLimitExceeded,
} from '@/shared/lib/errors';

import { connectChannelCallback } from '../api/channels-api';
import { isConnectableNetwork, isOauthNetwork, type ConnectableNetwork } from '../model/types';

type OauthCallbackPageProps = {
  workspaceId?: string;
  network: string;
};

function resolveWorkspaceId(workspaceId: string | undefined, page?: ChannelPage): string | undefined {
  return workspaceId ?? page?.workspaceId ?? page?.items?.[0]?.workspaceId;
}

export function OauthCallbackPage({ workspaceId, network }: OauthCallbackPageProps) {
  const t = useTranslations('channels');
  const communityT = useTranslations('communityMessages');
  const router = useRouter();
  const searchParams = useSearchParams();
  const queryClient = useQueryClient();
  const started = useRef(false);
  const communityStarted = useRef(false);
  const frozenOauth = useRef<ReturnType<typeof resolveCommunityMessagesOauthCallback> | null>(null);
  if (typeof window !== 'undefined' && frozenOauth.current === null) {
    frozenOauth.current = resolveCommunityMessagesOauthCallback();
  }
  const resolvedOauth = frozenOauth.current ?? {
    accessToken: null,
    vkGroupId: null,
    groupTokens: [],
    state: null,
    fragmentState: null,
    error: null,
    errorDescription: null,
    stateMismatch: false,
    session: null,
  };
  const communitySession = resolvedOauth.session;
  const communityOauth = typeof window !== 'undefined' && isCommunityMessagesOauthCallback(resolvedOauth);
  const communityReady = Boolean(
    communityOauth && resolvedOauth.accessToken && resolvedOauth.state && !resolvedOauth.stateMismatch && !resolvedOauth.error,
  );

  const code = searchParams.get('code') ?? '';
  const state = searchParams.get('state') ?? '';
  const deviceId = searchParams.get('device_id') ?? undefined;
  const projectId = searchParams.get('projectId') ?? undefined;
  const oauthError = searchParams.get('error') ?? resolvedOauth.error;
  const oauthErrorDescription = searchParams.get('error_description') ?? resolvedOauth.errorDescription;

  const validNetwork =
    isConnectableNetwork(network) && isOauthNetwork(network)
      ? (network as Extract<ConnectableNetwork, 'vk' | 'ok'>)
      : null;

  const communityMutation = useMutation({
    mutationFn: () => {
      const params = frozenOauth.current ?? resolveCommunityMessagesOauthCallback();
      const resolvedWorkspace = workspaceId ?? params.session?.workspaceId;
      if (params.stateMismatch) {
        throw new Error(communityT('oauthStateMismatch'));
      }
      if (!resolvedWorkspace || !params.accessToken || !params.state) {
        throw new Error(communityT('oauthMissing'));
      }
      return finishCommunityMessagesOauth(resolvedWorkspace, {
        accessToken: params.accessToken,
        accessTokens: oauthCallbackAccessTokens(params),
        state: params.state,
      });
    },
    onSuccess: (created) => {
      const resolvedWorkspace =
        workspaceId ?? created.workspaceId ?? frozenOauth.current?.session?.workspaceId ?? communitySession?.workspaceId;
      clearCommunityMessagesOauthSession();
      markCommunityMessagesOauthBatchReturned();
      if (resolvedWorkspace) {
        router.replace(`/app/${resolvedWorkspace}/messages`);
      }
    },
  });

  const mutation = useMutation({
    mutationFn: () => {
      if (!validNetwork) {
        throw new Error('Unsupported network');
      }
      return connectChannelCallback(validNetwork, {
        ...(workspaceId ? { workspaceId } : {}),
        projectId,
        code,
        state,
        deviceId,
      });
    },
    onSuccess: async (page) => {
      const resolvedWorkspace = resolveWorkspaceId(workspaceId, page);
      if (resolvedWorkspace) {
        await queryClient.invalidateQueries({ queryKey: queryKeys.channels.all(resolvedWorkspace) });
      }
    },
  });

  const resolvedWorkspaceId = resolveWorkspaceId(workspaceId, mutation.data);
  const communityWorkspaceId = workspaceId ?? communitySession?.workspaceId ?? resolvedOauth.session?.workspaceId;
  const communityBackHref = communityWorkspaceId ? `/app/${communityWorkspaceId}/messages` : '/login';
  const channelsBackHref = resolvedWorkspaceId ? `/app/${resolvedWorkspaceId}/channels` : '/login';
  const backHref = communityOauth || communitySession ? communityBackHref : channelsBackHref;
  const backLabel = communityOauth || communitySession ? communityT('backToMessages') : t('callback.back');

  useEffect(() => {
    if (!communityReady || communityStarted.current) {
      return;
    }
    communityStarted.current = true;
    communityMutation.mutate();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- run once on mount with callback params
  }, [communityReady]);

  useEffect(() => {
    if (communityOauth || started.current || !validNetwork || !code || !state) {
      return;
    }
    started.current = true;
    mutation.mutate();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- run once on mount with callback params
  }, [validNetwork, code, state, communityOauth]);

  if (communityOauth) {
    if (resolvedOauth.error) {
      return (
        <EmptyState
          icon={<XCircle className="h-6 w-6" aria-hidden />}
          title={communityT('oauthErrorTitle')}
          description={
            resolvedOauth.error === 'access_denied'
              ? communityT('oauthAccessDenied')
              : resolvedOauth.errorDescription || resolvedOauth.error
          }
          action={
            <Button asChild>
              <Link href={communityBackHref}>{communityT('backToMessages')}</Link>
            </Button>
          }
        />
      );
    }
    if (resolvedOauth.stateMismatch) {
      return (
        <EmptyState
          icon={<XCircle className="h-6 w-6" aria-hidden />}
          title={communityT('oauthErrorTitle')}
          description={communityT('oauthStateMismatch')}
          action={
            <Button asChild>
              <Link href={communityBackHref}>{communityT('backToMessages')}</Link>
            </Button>
          }
        />
      );
    }
    if (!communityReady) {
      return (
        <EmptyState
          icon={<XCircle className="h-6 w-6" aria-hidden />}
          title={communityT('oauthErrorTitle')}
          description={communityT('oauthMissing')}
          action={
            <Button asChild>
              <Link href={communityBackHref}>{communityT('backToMessages')}</Link>
            </Button>
          }
        />
      );
    }
    if (communityMutation.isError) {
      return (
        <EmptyState
          icon={<XCircle className="h-6 w-6" aria-hidden />}
          title={communityT('oauthErrorTitle')}
          description={getErrorMessage(communityMutation.error)}
          action={
            <Button asChild>
              <Link href={communityBackHref}>{communityT('backToMessages')}</Link>
            </Button>
          }
        />
      );
    }
    return (
      <div className="mx-auto flex max-w-lg flex-col gap-3" data-testid="community-messages-oauth-callback-loading">
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-20 w-full" />
        <p className="text-sm text-muted-foreground">{t('callback.loading')}</p>
      </div>
    );
  }

  if (oauthError) {
    return (
      <EmptyState
        icon={<XCircle className="h-6 w-6" aria-hidden />}
        title={t('callback.errorTitle')}
        description={
          oauthError === 'access_denied'
            ? t('callback.accessDenied')
            : oauthErrorDescription || oauthError
        }
        action={
          <Button asChild>
            <Link href={backHref}>{backLabel}</Link>
          </Button>
        }
      />
    );
  }

  if (!validNetwork) {
    return (
      <EmptyState
        icon={<XCircle className="h-6 w-6" aria-hidden />}
        title={t('callback.invalidNetwork')}
        description={t('callback.invalidNetworkBody')}
        action={
          <Button asChild>
            <Link href={backHref}>{backLabel}</Link>
          </Button>
        }
      />
    );
  }

  if (!code || !state) {
    return (
      <EmptyState
        icon={<XCircle className="h-6 w-6" aria-hidden />}
        title={t('callback.missingParams')}
        description={t('callback.missingParamsBody')}
        action={
          <Button asChild>
            <Link href={backHref}>{backLabel}</Link>
          </Button>
        }
      />
    );
  }

  if (mutation.isPending || (!mutation.isSuccess && !mutation.isError)) {
    return (
      <div className="mx-auto flex max-w-lg flex-col gap-3" data-testid="oauth-callback-loading">
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-20 w-full" />
        <p className="text-sm text-muted-foreground">{t('callback.loading')}</p>
      </div>
    );
  }

  if (mutation.isError) {
    const planLimit = isPlanLimitExceeded(mutation.error);
    return (
      <EmptyState
        icon={<XCircle className="h-6 w-6" aria-hidden />}
        title={planLimit ? t('planLimit.title') : t('callback.errorTitle')}
        description={planLimit ? t('planLimit.body') : getErrorMessage(mutation.error)}
        action={
          <div className="flex flex-wrap gap-2">
            <Button asChild>
              <Link href={backHref}>{backLabel}</Link>
            </Button>
            {planLimit && resolvedWorkspaceId ? (
              <Button asChild variant="outline">
                <Link href={`/app/${resolvedWorkspaceId}/billing`}>{t('planLimit.upgrade')}</Link>
              </Button>
            ) : null}
          </div>
        }
      />
    );
  }

  const notice = mutation.data?.notice;
  const skippedGroups = mutation.data?.skippedGroups ?? [];

  return (
    <EmptyState
      icon={<CheckCircle2 className="h-6 w-6" aria-hidden />}
      title={t('callback.successTitle')}
      description={notice || t('callback.successBody')}
      action={
        <div className="space-y-3">
          {skippedGroups.length > 0 && (
            <details className="max-w-sm text-left text-sm">
              <summary className="cursor-pointer">Не подключены ({skippedGroups.length})</summary>
              <ul className="max-h-48 overflow-auto break-words py-2">
                {skippedGroups.map((label) => <li key={label}>{label}</li>)}
              </ul>
            </details>
          )}
          <div className="flex flex-wrap justify-center gap-2">
            <Button
              type="button"
              onClick={() => router.push(`/app/${resolvedWorkspaceId}/channels`)}
              data-testid="oauth-callback-done"
            >
              {t('callback.back')}
            </Button>
            {notice && resolvedWorkspaceId && (
              <Button asChild variant="outline">
                <Link href={`/app/${resolvedWorkspaceId}/billing`}>{t('planLimit.upgrade')}</Link>
              </Button>
            )}
          </div>
        </div>
      }
    />
  );
}
