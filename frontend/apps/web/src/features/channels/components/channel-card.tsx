'use client';

import type { Channel, ChannelDiagnostics, Project, VkAccountConnection } from '@posts/api-client';
import {
  Badge,
  Button,
  ChannelStatusBadge,
  NetworkIcon,
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
  toast,
  type ChannelConnectionStatus,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslations } from 'next-intl';

import { queryKeys } from '@/shared/api-client';
import { getErrorMessage } from '@/shared/lib/errors';

import { StoryConnectButton } from '@/features/stories/components/story-connect-button';

import {
  checkChannel,
  deleteChannel,
  getChannelDiagnostics,
  updateChannel,
} from '../api/channels-api';
import { vkPublicationNotice } from '../model/vk-publication-notice';
import { channelTypeLabel } from '../model/channel-type-label';
import { toSocialNetwork } from '../model/network-map';
import type { ConnectableNetwork } from '../model/types';
import { isVkPersonalPage, isVkPersonalPagePublishBlocked } from '../model/vk-personal-page';

type ChannelCardProps = {
  channel: Channel;
  vkAccount?: VkAccountConnection;
  workspaceId: string;
  projects: Project[];
  canManage: boolean;
  onReconnect: (network: ConnectableNetwork) => void;
};

function isChannelStatus(value: string | undefined): value is ChannelConnectionStatus {
  return (
    value === 'active' ||
    value === 'reauth_required' ||
    value === 'no_permissions' ||
    value === 'disabled'
  );
}

export function ChannelCard({
  channel,
  vkAccount,
  workspaceId,
  projects,
  canManage,
  onReconnect,
}: ChannelCardProps) {
  const t = useTranslations('channels');
  const queryClient = useQueryClient();
  const [diagnosticsOpen, setDiagnosticsOpen] = useState(false);
  const [liveDiagnostics, setLiveDiagnostics] = useState<ChannelDiagnostics | null>(null);
  const icon = toSocialNetwork(channel.network ?? '');
  const status: ChannelConnectionStatus = isChannelStatus(channel.status)
    ? channel.status
    : 'disabled';
  const personalPage = isVkPersonalPage(channel);
  const personalPageBlocked = isVkPersonalPagePublishBlocked(channel);
  const notice =
    channel.network === 'vk' && status === 'active' && !personalPageBlocked
      ? vkPublicationNotice(vkAccount)
      : null;
  const statusReason = personalPageBlocked ? t('personalPages.vkIdHint') : channel.statusReason;

  const invalidate = async () => {
    await queryClient.invalidateQueries({ queryKey: queryKeys.channels.all(workspaceId) });
  };

  const checkMutation = useMutation({
    mutationFn: () => checkChannel(channel.id!),
    onSuccess: async (result) => {
      setLiveDiagnostics(result.diagnostics ?? null);
      setDiagnosticsOpen(true);
      await invalidate();
      toast({ title: t('actions.checkSuccess') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('actions.errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  const diagnosticsQuery = useQuery({
    queryKey: ['channel-diagnostics', channel.id],
    queryFn: () => getChannelDiagnostics(channel.id!),
    enabled: diagnosticsOpen && channel.network === 'vk' && !liveDiagnostics,
  });
  const diagnostics = liveDiagnostics ?? diagnosticsQuery.data;

  const disconnectMutation = useMutation({
    mutationFn: () => deleteChannel(channel.id!),
    onSuccess: async () => {
      await invalidate();
      toast({ title: t('actions.disconnectSuccess') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('actions.errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  const projectMutation = useMutation({
    mutationFn: (projectId: string) =>
      updateChannel(channel.id!, {
        projectId: projectId === '__none__' ? undefined : projectId,
      }),
    onSuccess: async () => {
      await invalidate();
      toast({ title: t('actions.projectUpdated') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('actions.errorTitle'),
        description: getErrorMessage(error),
      });
    },
  });

  return (
    <li
      className="flex flex-col gap-3 rounded-lg border border-border bg-card p-4"
      data-testid={`channel-card-${channel.id}`}
      data-channel-status={status}
      data-channel-kind={personalPage ? 'personal-page' : 'community'}
    >
      <div className="flex items-start justify-between gap-3">
        <div className="flex min-w-0 items-center gap-3">
          {icon ? <NetworkIcon network={icon} /> : null}
          <div className="min-w-0">
            <p className="truncate font-medium text-foreground">
              {channel.title ?? channel.username ?? channel.id}
            </p>
            {channel.username ? (
              <p className="truncate text-sm text-muted-foreground">{channel.username}</p>
            ) : null}
            <p
              className="truncate text-xs text-muted-foreground"
              data-testid={`channel-type-${channel.id}`}
            >
              {channelTypeLabel(channel.type)}
            </p>
          </div>
        </div>
        <div className="flex flex-wrap items-center justify-end gap-1">
          {personalPage ? (
            <Badge variant="outline" data-testid={`personal-page-badge-${channel.id}`}>
              {t('personalPages.badge')}
            </Badge>
          ) : null}
          {personalPageBlocked ? (
            <Badge variant="paused" data-channel-status="personal_page_blocked">
              {t('personalPages.publishUnavailable')}
            </Badge>
          ) : notice ? (
            <Badge variant="paused" data-channel-status={notice}>
              {t(notice)}
            </Badge>
          ) : (
            <ChannelStatusBadge status={status} label={t(`status.${status}`)} />
          )}
        </div>
      </div>

      {statusReason ? <p className="text-sm text-muted-foreground">{statusReason}</p> : null}

      {canManage ? (
        <div className="flex flex-col gap-2">
          <label
            className="text-xs font-medium text-muted-foreground"
            htmlFor={`project-${channel.id}`}
          >
            {t('project.label')}
          </label>
          <Select
            value={channel.projectId ?? '__none__'}
            onValueChange={(value) => projectMutation.mutate(value)}
          >
            <SelectTrigger id={`project-${channel.id}`} aria-label={t('project.label')}>
              <SelectValue placeholder={t('project.placeholder')} />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="__none__">{t('project.none')}</SelectItem>
              {projects.map((project) => (
                <SelectItem key={project.id} value={project.id!}>
                  {project.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      ) : null}

      {channel.network === 'vk' ? (
        <p className="text-xs text-muted-foreground" data-testid={`story-status-${channel.id}`}>
          {(channel.storyConnectionStatus ?? 'missing') === 'ready'
            ? t('storyConnect.ready')
            : t('storyConnect.missing')}
        </p>
      ) : null}

      {canManage ? (
        <div className="flex flex-wrap gap-2">
          {!personalPageBlocked &&
          (status === 'reauth_required' ||
            status === 'no_permissions' ||
            liveDiagnostics?.reauthRecommended) &&
          (channel.network === 'vk' ||
            channel.network === 'tg' ||
            channel.network === 'ok' ||
            channel.network === 'max') ? (
            <Button
              type="button"
              size="sm"
              onClick={() => onReconnect(channel.network as ConnectableNetwork)}
              data-testid={`reconnect-${channel.id}`}
            >
              {t('actions.reconnect')}
            </Button>
          ) : null}
          {channel.network === 'vk' && (channel.storyConnectionStatus ?? 'missing') !== 'ready' ? (
            <StoryConnectButton channelId={channel.id!} workspaceId={workspaceId} />
          ) : null}
          {channel.network === 'vk' ? (
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => setDiagnosticsOpen((open) => !open)}
              data-testid={`diagnostics-${channel.id}`}
            >
              {t('diagnostics.toggle')}
            </Button>
          ) : null}
          <Button
            type="button"
            size="sm"
            variant="outline"
            onClick={() => checkMutation.mutate()}
            disabled={checkMutation.isPending}
            data-testid={`check-${channel.id}`}
          >
            {t('actions.check')}
          </Button>
          <Button
            type="button"
            size="sm"
            variant="destructive"
            onClick={() => disconnectMutation.mutate()}
            disabled={disconnectMutation.isPending}
            data-testid={`disconnect-${channel.id}`}
          >
            {t('actions.disconnect')}
          </Button>
        </div>
      ) : null}

      {diagnosticsOpen && channel.network === 'vk' ? (
        <div
          className="space-y-1 text-xs text-muted-foreground"
          data-testid={`diagnostics-panel-${channel.id}`}
        >
          {diagnosticsQuery.isLoading && !diagnostics ? <p>{t('diagnostics.loading')}</p> : null}
          {diagnostics ? (
            <>
              <p>
                {t('diagnostics.connection', {
                  status: diagnostics.connectionStateLabel ?? diagnostics.connectionStatus ?? '',
                })}
              </p>
              <p>{diagnostics.publishingAvailability}</p>
              {diagnostics.errorExplanation || diagnostics.lastError ? (
                <p>
                  {t('diagnostics.lastError', {
                    error: diagnostics.errorExplanation ?? diagnostics.lastError ?? '',
                  })}
                </p>
              ) : null}
              <ul>
                {(diagnostics.permissions ?? []).map((permission) => (
                  <li key={permission.scope}>
                    {permission.scope}:{' '}
                    {permission.statusLabel ??
                      (permission.granted ? t('diagnostics.granted') : t('diagnostics.missing'))}
                    {permission.note ? `. ${permission.note}` : ''}
                  </li>
                ))}
              </ul>
              <p>{diagnostics.verifiedSummary}</p>
            </>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}
