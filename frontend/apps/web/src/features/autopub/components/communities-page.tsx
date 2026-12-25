'use client';

import type { Channel } from '@posts/api-client';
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
import { useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  deleteAutopubRule,
  listAutopubModules,
  listAutopubRules,
  patchAutopubRule,
  previewAutopubModule,
  runAutopubRule,
  type AutopubPreview,
  type AutopubRule,
} from '../api/autopub-api';
import { formatSchedule, formatWhen, moduleTitle } from '../model/modules';

type CommunitiesPageProps = {
  workspaceId: string;
};

export function AutopubCommunitiesPage({ workspaceId }: CommunitiesPageProps) {
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const queryClient = useQueryClient();
  const [moduleType, setModuleType] = useState('');
  const [channelId, setChannelId] = useState('');
  const [editing, setEditing] = useState<AutopubRule | null>(null);
  const [editTime, setEditTime] = useState('09:00');
  const [preview, setPreview] = useState<AutopubPreview | null>(null);

  const rulesQuery = useQuery({
    queryKey: queryKeys.autopub.rules(workspaceId, { moduleType, channelId }),
    queryFn: () =>
      listAutopubRules({
        workspaceId,
        moduleType: moduleType || undefined,
        channelId: channelId || undefined,
      }),
    enabled: canView,
  });
  const modulesQuery = useQuery({
    queryKey: queryKeys.autopub.modules(workspaceId),
    queryFn: listAutopubModules,
    enabled: canView,
  });
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });
  const vkChannels = useMemo(
    () => (channelsQuery.data?.items ?? []).filter((channel: Channel) => channel.network === 'vk'),
    [channelsQuery.data?.items],
  );

  const invalidate = () => queryClient.invalidateQueries({ queryKey: queryKeys.autopub.all(workspaceId) });

  const toggleMutation = useMutation({
    mutationFn: (rule: AutopubRule) => patchAutopubRule(rule.id, { enabled: !rule.enabled }),
    onSuccess: invalidate,
  });
  const runMutation = useMutation({
    mutationFn: (id: string) => runAutopubRule(id),
    onSuccess: invalidate,
  });
  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteAutopubRule(id),
    onSuccess: invalidate,
  });
  const saveMutation = useMutation({
    mutationFn: () => {
      if (!editing) throw new Error('Правило не выбрано');
      return patchAutopubRule(editing.id, { scheduleTime: editTime });
    },
    onSuccess: async () => {
      setEditing(null);
      await invalidate();
    },
  });

  if (!canView) {
    return (
      <EmptyState
        title="Недостаточно прав"
        description="Список подключений доступен участникам с правом просмотра автоматизаций."
      />
    );
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">Добавленные сообщества</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Здесь собраны подключённые модули автопубликаций. Можно включить правило, посмотреть пример и запустить его сразу.
        </p>
      </div>

      <div className="flex flex-wrap gap-3">
        <label className="text-sm">
          Модуль
          <select
            className="mt-1 block rounded-md border border-border bg-background px-3 py-2"
            value={moduleType}
            onChange={(event) => setModuleType(event.target.value)}
          >
            <option value="">Все модули</option>
            {(modulesQuery.data ?? []).map((module) => (
              <option key={module.type} value={module.type}>
                {module.title}
              </option>
            ))}
          </select>
        </label>
        <label className="text-sm">
          Сообщество
          <select
            className="mt-1 block rounded-md border border-border bg-background px-3 py-2"
            value={channelId}
            onChange={(event) => setChannelId(event.target.value)}
          >
            <option value="">Все сообщества</option>
            {vkChannels.map((channel) => (
              <option key={channel.id} value={channel.id}>
                {channel.title}
              </option>
            ))}
          </select>
        </label>
      </div>

      {rulesQuery.isLoading ? (
        <Skeleton className="h-40 rounded-xl" />
      ) : rulesQuery.isError ? (
        <EmptyState
          role="alert"
          title="Не удалось загрузить правила"
          description={getErrorMessage(rulesQuery.error)}
        />
      ) : (rulesQuery.data ?? []).length === 0 ? (
        <EmptyState
          title="Пока нет подключений"
          description="Откройте раздел Модули и нажмите Подключить у нужной карточки."
        />
      ) : (
        <div className="overflow-x-auto rounded-xl border border-border" data-testid="autopub-rules-table">
          <table className="min-w-full text-sm">
            <thead className="bg-muted/60 text-left">
              <tr>
                <th className="px-3 py-2 font-medium">Сообщество</th>
                <th className="px-3 py-2 font-medium">Модуль</th>
                <th className="px-3 py-2 font-medium">Расписание</th>
                <th className="px-3 py-2 font-medium">Статус</th>
                <th className="px-3 py-2 font-medium">Последний запуск</th>
                <th className="px-3 py-2 font-medium">Следующий запуск</th>
                <th className="px-3 py-2 font-medium">Действия</th>
              </tr>
            </thead>
            <tbody>
              {(rulesQuery.data ?? []).map((rule) => (
                <tr key={rule.id} className="border-t border-border">
                  <td className="px-3 py-2">{rule.channelTitle || rule.channelId}</td>
                  <td className="px-3 py-2">
                    <Badge>{moduleTitle(rule.moduleType)}</Badge>
                  </td>
                  <td className="px-3 py-2">{formatSchedule(rule)}</td>
                  <td className="px-3 py-2">
                    <label className="inline-flex items-center gap-2">
                      <input
                        type="checkbox"
                        checked={rule.enabled}
                        disabled={!canManage || toggleMutation.isPending}
                        onChange={() => toggleMutation.mutate(rule)}
                      />
                      {rule.enabled ? 'Включено' : 'Выключено'}
                    </label>
                  </td>
                  <td className="px-3 py-2">
                    <div>{formatWhen(rule.lastRunAt)}</div>
                    <div className="text-muted-foreground">
                      {rule.lastStatus ?? 'нет статуса'}
                      {rule.lastError ? `: ${rule.lastError}` : ''}
                    </div>
                  </td>
                  <td className="px-3 py-2">{formatWhen(rule.nextRunAt)}</td>
                  <td className="px-3 py-2">
                    <div className="flex flex-wrap gap-2">
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        disabled={!canManage}
                        onClick={() => {
                          setEditing(rule);
                          setEditTime(rule.scheduleTime ?? '09:00');
                        }}
                      >
                        Редактировать
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={async () => {
                          const data = await previewAutopubModule(rule.moduleType, {
                            workspaceId,
                            channelId: rule.channelId,
                            config: rule.config,
                          });
                          setPreview(data);
                        }}
                      >
                        Предпросмотр
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        disabled={!canManage || runMutation.isPending}
                        onClick={() => runMutation.mutate(rule.id)}
                      >
                        Запустить сейчас
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        disabled={!canManage || deleteMutation.isPending}
                        onClick={() => deleteMutation.mutate(rule.id)}
                      >
                        Удалить
                      </Button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <Dialog open={Boolean(editing)} onOpenChange={(open) => !open && setEditing(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Редактировать правило</DialogTitle>
            <DialogDescription>Измените время ежедневной публикации.</DialogDescription>
          </DialogHeader>
          <label className="block space-y-1 text-sm">
            Время
            <Input value={editTime} onChange={(event) => setEditTime(event.target.value)} />
          </label>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setEditing(null)}>
              Отмена
            </Button>
            <Button type="button" disabled={saveMutation.isPending} onClick={() => saveMutation.mutate()}>
              Сохранить
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={Boolean(preview)} onOpenChange={(open) => !open && setPreview(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Предпросмотр</DialogTitle>
            <DialogDescription>Пример поста по текущим настройкам правила.</DialogDescription>
          </DialogHeader>
          <pre className="whitespace-pre-wrap rounded-lg bg-muted p-3 text-sm">{preview?.text}</pre>
        </DialogContent>
      </Dialog>
    </div>
  );
}
