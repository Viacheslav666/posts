'use client';

import type { VkAccountConnection } from '@posts/api-client';
import {
  Badge,
  Button,
  ConfirmActionDialog,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Skeleton,
  toast,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslations } from 'next-intl';

import { queryKeys } from '@/shared/api-client';
import { getErrorMessage } from '@/shared/lib/errors';

import { checkVkConnection, getVkConnection, resumeVkPublications } from '../api/channels-api';

const PERMISSION_SCOPES = ['wall', 'groups', 'photos', 'video', 'docs'] as const;

type VkConnectionPanelProps = {
  workspaceId: string;
  canManage: boolean;
  onReconnect: () => void;
};

function formatWhen(value: string | null | undefined, fallback: string): string {
  if (!value) return fallback;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return fallback;
  return new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short' }).format(date);
}

function permissionFor(account: VkAccountConnection, scope: string) {
  return (account.permissions ?? []).find((row) => row.scope === scope);
}

export function VkConnectionPanel({ workspaceId, canManage, onReconnect }: VkConnectionPanelProps) {
  const t = useTranslations('channels.vkConnection');
  const queryClient = useQueryClient();
  const [errorAccount, setErrorAccount] = useState<VkAccountConnection | null>(null);
  const [resumeAccount, setResumeAccount] = useState<VkAccountConnection | null>(null);

  const connectionQuery = useQuery({
    queryKey: queryKeys.channels.vkConnection(workspaceId),
    queryFn: () => getVkConnection(workspaceId),
  });

  const invalidate = async () => {
    await queryClient.invalidateQueries({ queryKey: queryKeys.channels.all(workspaceId) });
  };

  const checkMutation = useMutation({
    mutationFn: () => checkVkConnection(workspaceId),
    onSuccess: async (data) => {
      queryClient.setQueryData(queryKeys.channels.vkConnection(workspaceId), data);
      await invalidate();
      toast({ title: t('checkSuccess') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  const resumeMutation = useMutation({
    mutationFn: (input: { accountId?: string; confirmOverdue: boolean }) =>
      resumeVkPublications(workspaceId, input),
    onSuccess: async (result) => {
      if (result.diagnostics) {
        queryClient.setQueryData(queryKeys.channels.vkConnection(workspaceId), result.diagnostics);
      }
      setResumeAccount(null);
      await invalidate();
      toast({
        title: (result.resumedCount ?? 0) > 0 ? t('resumeSuccess') : t('notResumed'),
        description: result.message,
      });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  if (connectionQuery.isLoading) {
    return (
      <section
        className="space-y-3 rounded-lg border border-border bg-card p-4"
        data-testid="vk-connection-loading"
      >
        <Skeleton className="h-6 w-56" />
        <Skeleton className="h-24 w-full" />
      </section>
    );
  }

  const accounts = connectionQuery.data?.accounts ?? [];
  if (accounts.length === 0) {
    return null;
  }

  return (
    <section
      className="space-y-4 rounded-lg border border-border bg-card p-4"
      data-testid="vk-connection-panel"
      aria-labelledby="vk-connection-title"
    >
      <h2 id="vk-connection-title" className="text-lg font-semibold">
        {t('title')}
      </h2>

      {accounts.map((account) => {
        const accountId = account.accountId ?? 'unknown';
        return (
          <article key={accountId} className="space-y-3" data-testid={`vk-account-${accountId}`}>
            {account.displayName ? (
              <p className="text-sm font-medium text-foreground">{account.displayName}</p>
            ) : null}

            <dl className="grid gap-2 text-sm sm:grid-cols-2">
              <div>
                <dt className="text-muted-foreground">{t('status')}</dt>
                <dd>
                  <Badge variant="outline" data-testid={`vk-connection-state-${accountId}`}>
                    {account.connectionStateLabel ?? account.connectionState ?? ''}
                  </Badge>
                </dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{t('lastRefresh')}</dt>
                <dd data-testid={`vk-last-refresh-${accountId}`}>
                  {formatWhen(account.lastRefreshAt, t('unknownTime'))}
                </dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{t('tokenExpires')}</dt>
                <dd data-testid={`vk-token-expires-${accountId}`}>
                  {formatWhen(account.tokenExpiresAt, t('unknownTime'))}
                </dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{t('linkedGroups')}</dt>
                <dd data-testid={`vk-linked-groups-${accountId}`}>
                  {account.linkedGroupCount ?? 0}
                </dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{t('waiting')}</dt>
                <dd data-testid={`vk-waiting-${accountId}`}>
                  {account.waitingPermissionsCount ?? 0}
                </dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{t('overdue')}</dt>
                <dd data-testid={`vk-overdue-${accountId}`}>{account.overdueWaitingCount ?? 0}</dd>
              </div>
            </dl>

            <div className="overflow-x-auto">
              <table
                className="w-full text-left text-sm"
                data-testid={`vk-permissions-${accountId}`}
              >
                <caption className="sr-only">{t('permissionsTitle')}</caption>
                <thead>
                  <tr className="border-b border-border text-muted-foreground">
                    <th className="py-2 pr-3 font-medium">{t('scopeColumn')}</th>
                    <th className="py-2 font-medium">{t('statusColumn')}</th>
                  </tr>
                </thead>
                <tbody>
                  {PERMISSION_SCOPES.map((scope) => {
                    const row = permissionFor(account, scope);
                    return (
                      <tr key={scope} className="border-b border-border/60">
                        <td className="py-2 pr-3">{t(`scopes.${scope}`)}</td>
                        <td className="py-2" data-testid={`vk-permission-${accountId}-${scope}`}>
                          {row?.statusLabel ?? t('missing')}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            <div className="flex flex-wrap gap-2">
              {canManage ? (
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  onClick={() => checkMutation.mutate()}
                  disabled={checkMutation.isPending}
                  data-testid="vk-connection-check"
                >
                  {t('check')}
                </Button>
              ) : null}
              {canManage ? (
                <Button
                  type="button"
                  size="sm"
                  onClick={onReconnect}
                  data-testid="vk-connection-reconnect"
                >
                  {t('reconnect')}
                </Button>
              ) : null}
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={() => setErrorAccount(account)}
                data-testid={`vk-connection-error-${accountId}`}
              >
                {t('errorDetails')}
              </Button>
              {canManage && account.canResumePublications ? (
                <Button
                  type="button"
                  size="sm"
                  onClick={() => {
                    if ((account.overdueWaitingCount ?? 0) > 0) {
                      setResumeAccount(account);
                      return;
                    }
                    resumeMutation.mutate({ accountId: account.accountId, confirmOverdue: false });
                  }}
                  disabled={resumeMutation.isPending}
                  data-testid={`vk-connection-resume-${accountId}`}
                >
                  {t('resume')}
                </Button>
              ) : null}
            </div>
          </article>
        );
      })}

      <Dialog open={errorAccount !== null} onOpenChange={(open) => !open && setErrorAccount(null)}>
        <DialogContent data-testid="vk-connection-error-dialog">
          <DialogHeader>
            <DialogTitle>{t('errorDialogTitle')}</DialogTitle>
            <DialogDescription>
              {errorAccount?.errorExplanation?.trim() || t('noError')}
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setErrorAccount(null)}>
              {t('errorDialogClose')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <ConfirmActionDialog
        open={resumeAccount !== null}
        onOpenChange={(open) => {
          if (!open) setResumeAccount(null);
        }}
        title={t('resumeConfirmTitle')}
        description={t('resumeConfirmBody')}
        confirmLabel={t('resumeConfirm')}
        cancelLabel={t('cancel')}
        destructive={false}
        busy={resumeMutation.isPending}
        testId="vk-resume-confirm-dialog"
        confirmTestId="vk-resume-confirm"
        onConfirm={() => {
          if (!resumeAccount) return;
          resumeMutation.mutate({
            accountId: resumeAccount.accountId,
            confirmOverdue: true,
          });
        }}
      />
    </section>
  );
}
