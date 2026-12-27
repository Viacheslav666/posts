'use client';

import type { Channel, CommunityConversation } from '@posts/api-client';
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  Input,
  Skeleton,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MessageSquare, RefreshCw } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useTranslations } from 'next-intl';

import {
  CommunityPicker,
  communityDisplayId,
  communityLabel,
  matchCommunities,
  parseVkGroupId,
  type CommunityPickerItem,
} from '@/components/channels/community-picker';
import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  connectCommunityMessages,
  disconnectCommunityMessages,
  getCommunityChatHistory,
  listCommunityConversations,
  listCommunityMessageConnections,
  markCommunityConversationRead,
  sendCommunityMessage,
  startCommunityMessagesOauth,
} from '../api/community-messages-api';
import {
  chunkGroupIds,
  clearCommunityMessagesOauthBatch,
  MAX_GROUPS_PER_OAUTH_BATCH,
  pendingBatchGroupIds,
  readCommunityMessagesOauthBatch,
  saveCommunityMessagesOauthBatch,
  uniquePositiveGroupIds,
  updateCommunityMessagesOauthBatchProgress,
  type CommunityMessagesOauthBatch,
} from '../lib/oauth-batch';
import { saveCommunityMessagesOauthSession } from '../lib/oauth-session';

type CommunityMessagesPageProps = {
  workspaceId: string;
};

function formatTime(value?: string): string {
  if (!value) {
    return '';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  return date.toLocaleString('ru-RU', {
    day: '2-digit',
    month: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function CommunityMessagesPage({ workspaceId }: CommunityMessagesPageProps) {
  const t = useTranslations('communityMessages');
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const canReply = useCan('posts.create', workspaceId);
  const queryClient = useQueryClient();

  const [connectionId, setConnectionId] = useState<string>('');
  const [filter, setFilter] = useState<'all' | 'unread'>('all');
  const [peerId, setPeerId] = useState<number | null>(null);
  const [draft, setDraft] = useState('');
  const [connectOpen, setConnectOpen] = useState(false);
  const [token, setToken] = useState('');
  const [vkGroupId, setVkGroupId] = useState('');
  const [communityQuery, setCommunityQuery] = useState('');
  const [manualOpen, setManualOpen] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [selectedChannelIds, setSelectedChannelIds] = useState<string[]>([]);
  const [statusFilter, setStatusFilter] = useState<'all' | 'connected' | 'disconnected'>('all');
  const [oauthBatch, setOauthBatch] = useState<CommunityMessagesOauthBatch | null>(null);
  const [batchNotice, setBatchNotice] = useState<string | null>(null);

  const communitiesQuery = useQuery({
    queryKey: queryKeys.communityMessages.communities(workspaceId),
    queryFn: () => listCommunityMessageConnections(workspaceId),
    enabled: canView,
    refetchInterval: 15_000,
  });
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView && connectOpen,
  });

  const communities = useMemo(() => communitiesQuery.data?.items ?? [], [communitiesQuery.data?.items]);
  const selected = communities.find((item) => item.id === connectionId) ?? communities[0];

  useEffect(() => {
    if (!connectionId && selected?.id) {
      setConnectionId(selected.id);
    }
  }, [connectionId, selected?.id]);

  const conversationsQuery = useQuery({
    queryKey: queryKeys.communityMessages.conversations(workspaceId, selected?.id ?? '', filter),
    queryFn: () =>
      listCommunityConversations({
        workspaceId,
        connectionId: selected!.id!,
        filter,
      }),
    enabled: canView && Boolean(selected?.id),
    refetchInterval: 8_000,
  });

  const conversations = useMemo(() => {
    const items = [...(conversationsQuery.data?.items ?? [])];
    items.sort((left, right) => {
      const unreadDelta = Number((right.unreadCount ?? 0) > 0) - Number((left.unreadCount ?? 0) > 0);
      if (unreadDelta !== 0) {
        return unreadDelta;
      }
      return Date.parse(right.lastMessageAt ?? '') - Date.parse(left.lastMessageAt ?? '');
    });
    return items;
  }, [conversationsQuery.data?.items]);
  const activeConversation = conversations.find((item) => item.peerId === peerId) ?? null;

  const historyQuery = useQuery({
    queryKey: queryKeys.communityMessages.history(workspaceId, selected?.id ?? '', peerId ?? 0),
    queryFn: () =>
      getCommunityChatHistory({
        workspaceId,
        connectionId: selected!.id!,
        peerId: peerId!,
      }),
    enabled: canView && Boolean(selected?.id) && peerId != null,
    refetchInterval: 5_000,
  });

  const connectMutation = useMutation({
    mutationFn: () => connectCommunityMessages(workspaceId, { accessToken: token.trim() }),
    onSuccess: async (created) => {
      setConnectOpen(false);
      setToken('');
      setActionError(null);
      if (created.id) {
        setConnectionId(created.id);
      }
      await queryClient.invalidateQueries({ queryKey: queryKeys.communityMessages.all(workspaceId) });
    },
    onError: (error) => setActionError(getErrorMessage(error, t('connectError'))),
  });

  const oauthMutation = useMutation({
    mutationFn: (groupIds: number[]) => {
      const ids = uniquePositiveGroupIds(groupIds);
      if (ids.length === 0) {
        throw new Error(t('oauthGroupRequired'));
      }
      if (ids.length > MAX_GROUPS_PER_OAUTH_BATCH) {
        throw new Error(t('oauthBatchLimit'));
      }
      return startCommunityMessagesOauth(workspaceId, {
        redirectUri: `${window.location.origin}/app/${workspaceId}/messages/callback`,
        vkGroupId: ids[0],
        vkGroupIds: ids,
      });
    },
    onSuccess: (started, groupIds) => {
      const ids = uniquePositiveGroupIds(groupIds);
      if (started.state) {
        saveCommunityMessagesOauthSession({
          workspaceId,
          state: started.state,
          vkGroupId: ids[0],
          vkGroupIds: ids,
        });
      }
      if (started.authorizationUrl) {
        window.location.assign(started.authorizationUrl);
      }
    },
    onError: (error) => {
      const batch = readCommunityMessagesOauthBatch();
      if (batch?.workspaceId === workspaceId) {
        const next = { ...batch, inFlight: false, awaitingContinue: true };
        updateCommunityMessagesOauthBatchProgress({ inFlight: false, awaitingContinue: true });
        setOauthBatch(next);
      }
      setActionError(getErrorMessage(error, t('oauthError')));
    },
  });

  const disconnectMutation = useMutation({
    mutationFn: (id: string) => disconnectCommunityMessages(workspaceId, id),
    onSuccess: async (_result, id) => {
      if (connectionId === id) {
        setConnectionId('');
        setPeerId(null);
      }
      await queryClient.invalidateQueries({ queryKey: queryKeys.communityMessages.all(workspaceId) });
    },
    onError: (error) => setActionError(getErrorMessage(error, t('disconnectError'))),
  });

  const confirmDisconnect = (id: string) => {
    if (!window.confirm(t('disconnectConfirm'))) {
      return;
    }
    disconnectMutation.mutate(id);
  };

  const sendMutation = useMutation({
    mutationFn: () =>
      sendCommunityMessage({
        workspaceId,
        connectionId: selected!.id!,
        peerId: peerId!,
        body: { text: draft.trim() },
      }),
    onSuccess: async () => {
      setDraft('');
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: queryKeys.communityMessages.history(workspaceId, selected?.id ?? '', peerId ?? 0),
        }),
        queryClient.invalidateQueries({
          queryKey: queryKeys.communityMessages.conversations(workspaceId, selected?.id ?? '', filter),
        }),
      ]);
    },
    onError: (error) => setActionError(getErrorMessage(error, t('sendError'))),
  });

  const openConversation = async (conversation: CommunityConversation) => {
    if (conversation.peerId == null || !selected?.id) {
      return;
    }
    setPeerId(conversation.peerId);
    setActionError(null);
    if ((conversation.unreadCount ?? 0) > 0) {
      try {
        await markCommunityConversationRead({
          workspaceId,
          connectionId: selected.id,
          peerId: conversation.peerId,
        });
        await queryClient.invalidateQueries({
          queryKey: queryKeys.communityMessages.conversations(workspaceId, selected.id, filter),
        });
      } catch (error) {
        setActionError(getErrorMessage(error, t('readError')));
      }
    }
  };

  const messages = historyQuery.data?.items ?? [];
  const emptyCommunities = !communitiesQuery.isLoading && communities.length === 0;

  const headerTitle = useMemo(() => selected?.title ?? t('title'), [selected?.title, t]);
  const vkChannels = useMemo(
    () =>
      (channelsQuery.data?.items ?? []).filter(
        (channel) => channel.network === 'vk' && channel.status !== 'disabled',
      ),
    [channelsQuery.data?.items],
  );
  const connectionByGroupId = useMemo(() => {
    const map = new Map<number, (typeof communities)[number]>();
    for (const item of communities) {
      if (item.vkGroupId != null) {
        map.set(item.vkGroupId, item);
      }
    }
    return map;
  }, [communities]);
  const filteredVkChannels = useMemo(() => {
    const matched = matchCommunities(vkChannels, communityQuery);
    if (statusFilter === 'all') {
      return matched;
    }
    return matched.filter((channel) => {
      const groupId = parseVkGroupId(channel.externalId);
      const connected = groupId != null && connectionByGroupId.has(groupId);
      return statusFilter === 'connected' ? connected : !connected;
    });
  }, [communityQuery, connectionByGroupId, statusFilter, vkChannels]);
  const selectedChannels = useMemo(
    () => vkChannels.filter((channel) => channel.id && selectedChannelIds.includes(channel.id)),
    [selectedChannelIds, vkChannels],
  );
  const selectedUnconnectedGroupIds = useMemo(
    () =>
      uniquePositiveGroupIds(
        selectedChannels.map((channel) => {
          const groupId = parseVkGroupId(channel.externalId);
          if (groupId == null || connectionByGroupId.has(groupId)) {
            return undefined;
          }
          return groupId;
        }),
      ),
    [connectionByGroupId, selectedChannels],
  );
  const selectedConnected = useMemo(
    () =>
      selectedChannels
        .map((channel) => {
          const groupId = parseVkGroupId(channel.externalId);
          return groupId != null ? connectionByGroupId.get(groupId) : undefined;
        })
        .filter((item): item is (typeof communities)[number] => Boolean(item?.id)),
    [connectionByGroupId, selectedChannels],
  );
  const unconnectedGroupIds = useMemo(
    () =>
      uniquePositiveGroupIds(
        vkChannels.map((channel) => {
          const groupId = parseVkGroupId(channel.externalId);
          if (groupId == null || connectionByGroupId.has(groupId)) {
            return undefined;
          }
          return groupId;
        }),
      ),
    [connectionByGroupId, vkChannels],
  );
  const pendingOauthGroupIds = useMemo(() => {
    if (!oauthBatch || oauthBatch.workspaceId !== workspaceId) {
      return [];
    }
    return pendingBatchGroupIds(oauthBatch, connectionByGroupId.keys());
  }, [connectionByGroupId, oauthBatch, workspaceId]);
  const nextBatchSize = Math.min(MAX_GROUPS_PER_OAUTH_BATCH, pendingOauthGroupIds.length);

  const persistBatch = (batch: CommunityMessagesOauthBatch | null) => {
    if (!batch) {
      clearCommunityMessagesOauthBatch();
      setOauthBatch(null);
      return;
    }
    saveCommunityMessagesOauthBatch(batch);
    setOauthBatch(batch);
  };

  const startOauthBatch = (groupIds: number[]) => {
    const ids = uniquePositiveGroupIds(groupIds);
    if (ids.length === 0) {
      setActionError(t('noGroupsToConnect'));
      return;
    }
    setActionError(null);
    setBatchNotice(null);
    const chunks = chunkGroupIds(ids);
    const firstBatch = chunks[0] ?? [];
    if (ids.length > MAX_GROUPS_PER_OAUTH_BATCH) {
      persistBatch({
        workspaceId,
        targetGroupIds: ids,
        inFlight: true,
        awaitingContinue: false,
      });
    } else {
      persistBatch(null);
    }
    oauthMutation.mutate(firstBatch);
  };

  const continueOauthBatch = () => {
    const pending = pendingOauthGroupIds;
    if (pending.length === 0) {
      persistBatch(null);
      return;
    }
    const nextBatch = chunkGroupIds(pending)[0] ?? [];
    updateCommunityMessagesOauthBatchProgress({ inFlight: true, awaitingContinue: false });
    setOauthBatch((current) =>
      current
        ? { ...current, inFlight: true, awaitingContinue: false }
        : {
            workspaceId,
            targetGroupIds: pending,
            inFlight: true,
            awaitingContinue: false,
          },
    );
    oauthMutation.mutate(nextBatch);
  };

  const stopOauthBatch = () => {
    persistBatch(null);
    setBatchNotice(null);
  };

  const toggleChannelSelection = (channelId: string) => {
    setSelectedChannelIds((current) =>
      current.includes(channelId) ? current.filter((id) => id !== channelId) : [...current, channelId],
    );
  };

  const disconnectSelected = () => {
    if (selectedConnected.length === 0) {
      return;
    }
    if (!window.confirm(t('disconnectSelectedConfirm', { count: selectedConnected.length }))) {
      return;
    }
    void (async () => {
      try {
        for (const connection of selectedConnected) {
          if (connection.id) {
            await disconnectCommunityMessages(workspaceId, connection.id);
          }
        }
        setSelectedChannelIds([]);
        await queryClient.invalidateQueries({ queryKey: queryKeys.communityMessages.all(workspaceId) });
      } catch (error) {
        setActionError(getErrorMessage(error, t('disconnectError')));
      }
    })();
  };

  useEffect(() => {
    const stored = readCommunityMessagesOauthBatch();
    if (!stored || stored.workspaceId !== workspaceId) {
      return;
    }
    const restored =
      stored.inFlight ? { ...stored, inFlight: false, awaitingContinue: true } : stored;
    if (stored.inFlight) {
      updateCommunityMessagesOauthBatchProgress({ inFlight: false, awaitingContinue: true });
    }
    setOauthBatch(restored);
    setConnectOpen(true);
  }, [workspaceId]);

  useEffect(() => {
    if (!oauthBatch || oauthBatch.workspaceId !== workspaceId || communitiesQuery.isLoading) {
      return;
    }
    if (!oauthBatch.awaitingContinue) {
      return;
    }
    const pending = pendingBatchGroupIds(oauthBatch, connectionByGroupId.keys());
    const connectedCount = oauthBatch.targetGroupIds.length - pending.length;
    if (pending.length === 0) {
      setBatchNotice(
        t('batchDone', { connected: connectedCount, total: oauthBatch.targetGroupIds.length }),
      );
      persistBatch(null);
    }
  }, [communitiesQuery.isLoading, connectionByGroupId, oauthBatch, t, workspaceId]);

  if (!canView) {
    return (
      <EmptyState
        title={t('forbiddenTitle')}
        description={t('forbiddenDescription')}
        data-testid="community-messages-forbidden"
      />
    );
  }

  return (
    <div className="flex h-[calc(100vh-8rem)] min-h-[32rem] flex-col gap-4" data-testid="community-messages-page">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          {canManage ? (
            <Button data-testid="community-messages-connect" onClick={() => setConnectOpen(true)}>
              {t('connect')}
            </Button>
          ) : null}
          {canManage && selected?.id ? (
            <Button
              variant="outline"
              data-testid="community-messages-disconnect"
              onClick={() => confirmDisconnect(selected.id!)}
              disabled={disconnectMutation.isPending}
            >
              {t('disconnect')}
            </Button>
          ) : null}
        </div>
      </div>

      {actionError ? (
        <p className="text-sm text-destructive" data-testid="community-messages-error">
          {actionError}
        </p>
      ) : null}
      {batchNotice ? (
        <p className="text-sm text-muted-foreground" data-testid="community-messages-batch-done">
          {batchNotice}
        </p>
      ) : null}

      {communitiesQuery.isError ? (
        <EmptyState
          title={t('loadErrorTitle')}
          description={getErrorMessage(communitiesQuery.error, t('loadError'))}
        />
      ) : null}

      {emptyCommunities ? (
        <EmptyState
          icon={<MessageSquare className="h-8 w-8" />}
          title={t('emptyCommunitiesTitle')}
          description={t('emptyCommunitiesDescription')}
          data-testid="community-messages-empty"
        />
      ) : (
        <div className="grid min-h-0 flex-1 overflow-hidden rounded-lg border md:grid-cols-[22rem_1fr]">
          <aside className="flex min-h-0 flex-col border-b md:border-b-0 md:border-r">
            <div className="space-y-3 border-b p-3">
              <label className="block text-xs font-medium text-muted-foreground" htmlFor="community-messages-selector-search">
                {t('community')}
              </label>
              <CommunityPicker
                communities={communities.map(
                  (item): CommunityPickerItem => ({
                    id: item.id,
                    title: item.title,
                    username: item.screenName,
                    externalId: item.vkGroupId != null ? String(item.vkGroupId) : undefined,
                  }),
                )}
                value={selected?.id ?? ''}
                onChange={(id) => {
                  setConnectionId(id);
                  setPeerId(null);
                }}
                testId="community-messages-selector"
              />
              <div className="flex gap-2">
                <Button
                  size="sm"
                  variant={filter === 'all' ? 'default' : 'outline'}
                  data-testid="community-messages-filter-all"
                  onClick={() => setFilter('all')}
                >
                  {t('filterAll')}
                </Button>
                <Button
                  size="sm"
                  variant={filter === 'unread' ? 'default' : 'outline'}
                  data-testid="community-messages-filter-unread"
                  onClick={() => setFilter('unread')}
                >
                  {t('filterUnread')}
                </Button>
              </div>
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto" data-testid="community-messages-conversations">
              {conversationsQuery.isLoading ? (
                <div className="space-y-2 p-3">
                  <Skeleton className="h-14 w-full" />
                  <Skeleton className="h-14 w-full" />
                </div>
              ) : conversationsQuery.isError ? (
                <p className="p-3 text-sm text-destructive">
                  {getErrorMessage(conversationsQuery.error, t('conversationsError'))}
                </p>
              ) : conversations.length === 0 ? (
                <p className="p-3 text-sm text-muted-foreground">{t('emptyConversations')}</p>
              ) : (
                conversations.map((conversation) => (
                  <button
                    key={conversation.peerId}
                    type="button"
                    data-testid={`community-conversation-${conversation.peerId}`}
                    className={`flex w-full items-start gap-3 border-b px-3 py-3 text-left hover:bg-muted/60 ${
                      peerId === conversation.peerId ? 'bg-muted' : ''
                    }`}
                    onClick={() => void openConversation(conversation)}
                  >
                    <Avatar src={conversation.avatarUrl} name={conversation.title} />
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center justify-between gap-2">
                        <span className="truncate font-medium">{conversation.title}</span>
                        <span className="shrink-0 text-xs text-muted-foreground">
                          {formatTime(conversation.lastMessageAt)}
                        </span>
                      </div>
                      <div className="mt-1 flex items-center justify-between gap-2">
                        <span className="truncate text-sm text-muted-foreground">
                          {conversation.lastMessage || t('noText')}
                        </span>
                        {(conversation.unreadCount ?? 0) > 0 ? (
                          <Badge data-testid={`community-unread-${conversation.peerId}`}>
                            {conversation.unreadCount}
                          </Badge>
                        ) : null}
                      </div>
                    </div>
                  </button>
                ))
              )}
            </div>
          </aside>

          <section className="flex min-h-0 flex-col">
            <div className="flex items-center justify-between border-b px-4 py-3">
              <div>
                <p className="font-medium">{activeConversation?.title ?? headerTitle}</p>
                <p className="text-xs text-muted-foreground">{selected?.title}</p>
              </div>
              <Button
                size="sm"
                variant="outline"
                data-testid="community-messages-refresh"
                onClick={() => {
                  void conversationsQuery.refetch();
                  void historyQuery.refetch();
                }}
              >
                <RefreshCw className="mr-2 h-4 w-4" />
                {t('refresh')}
              </Button>
            </div>
            <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-4" data-testid="community-messages-thread">
              {peerId == null ? (
                <EmptyState title={t('pickConversationTitle')} description={t('pickConversationDescription')} />
              ) : historyQuery.isLoading ? (
                <Skeleton className="h-24 w-full" />
              ) : historyQuery.isError ? (
                <p className="text-sm text-destructive">
                  {getErrorMessage(historyQuery.error, t('historyError'))}
                </p>
              ) : messages.length === 0 ? (
                <p className="text-sm text-muted-foreground">{t('emptyHistory')}</p>
              ) : (
                messages.map((message) => (
                  <div
                    key={message.id}
                    className={`max-w-[80%] rounded-lg px-3 py-2 text-sm ${
                      message.outgoing ? 'ml-auto bg-primary text-primary-foreground' : 'bg-muted'
                    }`}
                  >
                    <p className="text-xs opacity-80">{message.senderName}</p>
                    <p className="whitespace-pre-wrap">{message.text || t('noText')}</p>
                    <p className="mt-1 text-[11px] opacity-70">{formatTime(message.sentAt)}</p>
                  </div>
                ))
              )}
            </div>
            {peerId != null ? (
              <form
                className="flex gap-2 border-t p-3"
                onSubmit={(event) => {
                  event.preventDefault();
                  if (!canReply || !draft.trim()) {
                    return;
                  }
                  sendMutation.mutate();
                }}
              >
                <textarea
                  data-testid="community-messages-reply"
                  className="min-h-[4.5rem] flex-1 rounded-md border bg-background px-3 py-2 text-sm"
                  placeholder={canReply ? t('replyPlaceholder') : t('replyForbidden')}
                  value={draft}
                  disabled={!canReply || sendMutation.isPending}
                  onChange={(event) => setDraft(event.target.value)}
                />
                <Button
                  type="submit"
                  data-testid="community-messages-send"
                  disabled={!canReply || !draft.trim() || sendMutation.isPending}
                >
                  {t('send')}
                </Button>
              </form>
            ) : null}
          </section>
        </div>
      )}

      <Dialog
        open={connectOpen}
        onOpenChange={(open) => {
          setConnectOpen(open);
          if (!open) {
            setCommunityQuery('');
            setManualOpen(false);
            setToken('');
            setVkGroupId('');
            setSelectedChannelIds([]);
            setStatusFilter('all');
          }
        }}
      >
        <DialogContent
          className="max-h-[90vh] w-[calc(100%-2rem)] max-w-xl overflow-x-hidden overflow-y-auto"
          data-testid="community-messages-connect-dialog"
        >
          <DialogHeader className="min-w-0">
            <DialogTitle>{t('connectTitle')}</DialogTitle>
            <DialogDescription>{t('connectDescription')}</DialogDescription>
          </DialogHeader>
          <div className="min-w-0 space-y-3">
            <label className="block text-sm font-medium" htmlFor="community-messages-connect-search">
              {t('searchCommunities')}
            </label>
            <Input
              id="community-messages-connect-search"
              data-testid="community-messages-connect-search"
              type="search"
              value={communityQuery}
              onChange={(event) => setCommunityQuery(event.target.value)}
              placeholder={t('searchCommunities')}
            />
            {oauthBatch?.awaitingContinue && pendingOauthGroupIds.length > 0 ? (
              <div
                className="space-y-2 rounded-md border border-border p-3"
                data-testid="community-messages-batch-progress"
              >
                <p className="text-sm">
                  {t('batchProgress', {
                    connected: oauthBatch.targetGroupIds.length - pendingOauthGroupIds.length,
                    total: oauthBatch.targetGroupIds.length,
                    remaining: pendingOauthGroupIds.length,
                  })}
                </p>
                <p className="text-xs text-muted-foreground">{t('batchSafeLimit')}</p>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    data-testid="community-messages-batch-continue"
                    disabled={oauthMutation.isPending}
                    onClick={() => continueOauthBatch()}
                  >
                    {t('batchContinue', { count: nextBatchSize })}
                  </Button>
                  <Button
                    type="button"
                    variant="outline"
                    data-testid="community-messages-batch-stop"
                    onClick={() => stopOauthBatch()}
                  >
                    {t('batchStop')}
                  </Button>
                </div>
              </div>
            ) : null}
            {channelsQuery.isLoading ? (
              <Skeleton className="h-24 w-full" />
            ) : vkChannels.length === 0 ? (
              <p className="text-sm text-muted-foreground">{t('noWorkspaceCommunities')}</p>
            ) : (
              <>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    data-testid="community-messages-select-visible"
                    onClick={() =>
                      setSelectedChannelIds((current) => [
                        ...new Set([
                          ...current,
                          ...filteredVkChannels.map((channel) => channel.id).filter((id): id is string => Boolean(id)),
                        ]),
                      ])
                    }
                  >
                    {t('selectVisible')}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    data-testid="community-messages-clear-selection"
                    onClick={() => setSelectedChannelIds([])}
                  >
                    {t('clearSelection')}
                  </Button>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Button
                    size="sm"
                    variant={statusFilter === 'all' ? 'default' : 'outline'}
                    data-testid="community-messages-status-all"
                    onClick={() => setStatusFilter('all')}
                  >
                    {t('statusFilterAll')}
                  </Button>
                  <Button
                    size="sm"
                    variant={statusFilter === 'disconnected' ? 'default' : 'outline'}
                    data-testid="community-messages-status-disconnected"
                    onClick={() => setStatusFilter('disconnected')}
                  >
                    {t('statusFilterDisconnected')}
                  </Button>
                  <Button
                    size="sm"
                    variant={statusFilter === 'connected' ? 'default' : 'outline'}
                    data-testid="community-messages-status-connected"
                    onClick={() => setStatusFilter('connected')}
                  >
                    {t('statusFilterConnected')}
                  </Button>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    size="sm"
                    data-testid="community-messages-connect-selected"
                    disabled={selectedUnconnectedGroupIds.length === 0 || oauthMutation.isPending}
                    onClick={() => startOauthBatch(selectedUnconnectedGroupIds)}
                  >
                    {t('connectSelected', { count: selectedUnconnectedGroupIds.length })}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    data-testid="community-messages-connect-all"
                    disabled={unconnectedGroupIds.length === 0 || oauthMutation.isPending}
                    onClick={() => startOauthBatch(unconnectedGroupIds)}
                  >
                    {t('connectAll')}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    data-testid="community-messages-disconnect-selected"
                    disabled={selectedConnected.length === 0 || disconnectMutation.isPending}
                    onClick={() => disconnectSelected()}
                  >
                    {t('disconnectSelected', { count: selectedConnected.length })}
                  </Button>
                </div>
                <p className="text-xs text-muted-foreground">{t('batchSafeLimit')}</p>
                <ul
                  className="max-h-56 min-w-0 divide-y divide-border overflow-x-hidden overflow-y-auto rounded-md border border-border"
                  data-testid="community-messages-connect-list"
                >
                  {filteredVkChannels.length === 0 ? (
                    <li className="px-3 py-3 text-sm text-muted-foreground">{t('noSearchResults')}</li>
                  ) : (
                    filteredVkChannels.map((channel: Channel) => {
                      const groupId = parseVkGroupId(channel.externalId);
                      const connected = groupId != null ? connectionByGroupId.get(groupId) : undefined;
                      const channelId = channel.id ?? '';
                      return (
                        <li
                          key={channel.id}
                          className="flex min-w-0 flex-col gap-2 px-3 py-2 sm:flex-row sm:items-center sm:justify-between"
                          data-testid={`community-messages-connect-item-${channel.id}`}
                        >
                          <label className="flex min-w-0 flex-1 items-start gap-2">
                            <input
                              type="checkbox"
                              className="mt-1 h-4 w-4 shrink-0"
                              checked={selectedChannelIds.includes(channelId)}
                              disabled={!channelId}
                              data-testid={`community-messages-select-${channel.id}`}
                              onChange={() => {
                                if (channelId) {
                                  toggleChannelSelection(channelId);
                                }
                              }}
                            />
                            <span className="min-w-0">
                              <span className="block truncate text-sm font-medium">{communityLabel(channel)}</span>
                              <span className="block truncate text-xs text-muted-foreground">
                                ID {communityDisplayId(channel)}
                              </span>
                            </span>
                          </label>
                          {connected?.id ? (
                            <Button
                              type="button"
                              size="sm"
                              variant="outline"
                              className="shrink-0"
                              data-testid={`community-messages-disconnect-${channel.id}`}
                              disabled={disconnectMutation.isPending}
                              onClick={() => confirmDisconnect(connected.id!)}
                            >
                              {t('disconnect')}
                            </Button>
                          ) : (
                            <Button
                              type="button"
                              size="sm"
                              className="shrink-0"
                              data-testid={`community-messages-connect-${channel.id}`}
                              disabled={!groupId || oauthMutation.isPending}
                              title={!groupId ? t('missingGroupId') : undefined}
                              onClick={() => {
                                if (!groupId) {
                                  return;
                                }
                                setVkGroupId(String(groupId));
                                oauthMutation.mutate([groupId]);
                              }}
                            >
                              {t('connectCommunity')}
                            </Button>
                          )}
                        </li>
                      );
                    })
                  )}
                </ul>
              </>
            )}
            <details
              open={manualOpen}
              onToggle={(event) => setManualOpen((event.target as HTMLDetailsElement).open)}
            >
              <summary className="cursor-pointer text-sm font-medium">{t('manualConnect')}</summary>
              <div className="mt-3 space-y-3">
                <label className="block text-sm font-medium" htmlFor="community-token">
                  {t('tokenLabel')}
                </label>
                <Input
                  id="community-token"
                  data-testid="community-messages-token"
                  value={token}
                  onChange={(event) => setToken(event.target.value)}
                  placeholder={t('tokenPlaceholder')}
                />
                <p className="text-xs text-muted-foreground">{t('tokenHint')}</p>
                <label className="block text-sm font-medium" htmlFor="community-group-id">
                  {t('groupIdLabel')}
                </label>
                <Input
                  id="community-group-id"
                  data-testid="community-messages-group-id"
                  value={vkGroupId}
                  onChange={(event) => setVkGroupId(event.target.value)}
                  placeholder={t('groupIdPlaceholder')}
                  inputMode="numeric"
                />
                <p className="text-xs text-muted-foreground">{t('groupIdHint')}</p>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    variant="outline"
                    data-testid="community-messages-oauth"
                    onClick={() => {
                      const parsedGroupId = Number.parseInt(vkGroupId.trim(), 10);
                      if (!Number.isFinite(parsedGroupId) || parsedGroupId <= 0) {
                        setActionError(t('oauthGroupRequired'));
                        return;
                      }
                      oauthMutation.mutate([parsedGroupId]);
                    }}
                    disabled={oauthMutation.isPending}
                  >
                    {t('oauth')}
                  </Button>
                  <Button
                    type="button"
                    data-testid="community-messages-connect-submit"
                    onClick={() => connectMutation.mutate()}
                    disabled={!token.trim() || connectMutation.isPending}
                  >
                    {t('connectSubmit')}
                  </Button>
                </div>
              </div>
            </details>
          </div>
          <DialogFooter className="min-w-0">
            <Button type="button" variant="outline" className="shrink-0" onClick={() => setConnectOpen(false)}>
              {t('close')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  );
}

function Avatar({ src, name }: { src?: string; name?: string }) {
  if (src) {
    return (
      <span
        aria-hidden
        className="h-10 w-10 shrink-0 rounded-full bg-cover bg-center"
        style={{ backgroundImage: `url("${src.replace(/"/g, '')}")` }}
      />
    );
  }
  return (
    <div className="flex h-10 w-10 items-center justify-center rounded-full bg-muted text-sm font-medium">
      {(name ?? '?').slice(0, 1)}
    </div>
  );
}
