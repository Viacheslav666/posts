'use client';

import { Button, EmptyState } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { auditCommunity } from '../api/tools-api';
import { VkChannelSelect } from './vk-channel-select';

export function CommunityAuditPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const [channelId, setChannelId] = useState('');
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, network: 'vk', limit: 100 }),
    enabled: canView,
  });
  const channels = useMemo(
    () => (channelsQuery.data?.items ?? []).filter((channel) => channel.network === 'vk'),
    [channelsQuery.data?.items],
  );
  const selectedId = channelId || channels[0]?.id || '';
  const auditQuery = useQuery({
    queryKey: queryKeys.tools.audit(workspaceId, selectedId),
    queryFn: () => auditCommunity(selectedId),
    enabled: canView && Boolean(selectedId),
  });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  return (
    <div className="mx-auto max-w-2xl space-y-4" data-testid="tools-audit-page">
      <div>
        <h1 className="text-2xl font-semibold">Аудит сообщества</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Сводка по подключённому сообществу: участники, стена, фото и видео. Массовое удаление запускайте
          частями: не больше 1000 постов или фото за один запуск.
        </p>
      </div>
      {channels.length > 0 ? (
        <VkChannelSelect channels={channels} value={selectedId} onChange={setChannelId} />
      ) : (
        <EmptyState title="Нет сообществ VK" description="Подключите сообщество в разделе Группы." />
      )}
      {auditQuery.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(auditQuery.error)}
        </p>
      ) : null}
      {auditQuery.data ? (
        <dl className="grid gap-2 rounded-lg border border-border p-4 text-sm" data-testid="tools-audit-result">
          <div>Название: {auditQuery.data.title}</div>
          <div>owner_id: {auditQuery.data.ownerId}</div>
          <div>Участники: {auditQuery.data.membersCount ?? 'нет данных'}</div>
          <div>Посты на стене: {auditQuery.data.wallCount ?? 'нет данных'}</div>
          <div>Фото: {auditQuery.data.photoCount ?? 'нет данных'}</div>
          <div>Видео: {auditQuery.data.videoCount ?? 'нет данных'}</div>
          {(auditQuery.data.notes ?? []).map((note) => (
            <p key={note} className="text-muted-foreground">
              {note}
            </p>
          ))}
        </dl>
      ) : null}
      <Button type="button" variant="outline" onClick={() => void auditQuery.refetch()} disabled={!selectedId}>
        Обновить
      </Button>
    </div>
  );
}
