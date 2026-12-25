'use client';

import type { Channel } from '@posts/api-client';
import { Badge, Button, EmptyState, Skeleton } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useSearchParams } from 'next/navigation';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  createBotConfig,
  deleteBotConfig,
  listBotConfigs,
  listBotLogs,
  listBotTypes,
  patchBotConfig,
} from '../api/bots-api';
import type { VkBotConfig, VkBotType } from '../model/types';

type BotsPageProps = {
  workspaceId: string;
};

export function BotsPage({ workspaceId }: BotsPageProps) {
  const searchParams = useSearchParams();
  const initialTab = searchParams.get('tab') === 'connected' ? 'connected' : 'types';
  const [tab, setTab] = useState<'types' | 'connected'>(initialTab);
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const queryClient = useQueryClient();

  const typesQuery = useQuery({
    queryKey: queryKeys.bots.types(),
    queryFn: listBotTypes,
    enabled: canView,
  });
  const configsQuery = useQuery({
    queryKey: queryKeys.bots.configs(workspaceId),
    queryFn: () => listBotConfigs(workspaceId),
    enabled: canView,
  });
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });

  const vkChannels = useMemo(
    () =>
      (channelsQuery.data?.items ?? []).filter(
        (channel) => channel.network === 'vk' && channel.status === 'active',
      ),
    [channelsQuery.data?.items],
  );

  if (!canView) {
    return (
      <EmptyState title="Нет доступа" description="Недостаточно прав для просмотра ботов сообществ." />
    );
  }

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-4" data-testid="bots-page">
      <div>
        <h1 className="text-2xl font-semibold text-foreground">Боты</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Боты сообществ VK: первокоммент, истории, чат, команды и совмещаемые сервисы.
        </p>
      </div>
      <div className="flex gap-2" role="tablist" aria-label="Разделы ботов">
        <Button
          type="button"
          variant={tab === 'types' ? 'default' : 'outline'}
          data-testid="bots-tab-types"
          onClick={() => setTab('types')}
        >
          Виды ботов
        </Button>
        <Button
          type="button"
          variant={tab === 'connected' ? 'default' : 'outline'}
          data-testid="bots-tab-connected"
          onClick={() => setTab('connected')}
        >
          Подключённые сообщества
        </Button>
      </div>
      {tab === 'types' ? (
        <BotTypesPanel
          types={typesQuery.data ?? []}
          loading={typesQuery.isLoading || channelsQuery.isLoading}
          error={typesQuery.error ?? channelsQuery.error}
          channels={vkChannels}
          canManage={canManage}
          workspaceId={workspaceId}
          onCreated={() => {
            void queryClient.invalidateQueries({ queryKey: queryKeys.bots.configs(workspaceId) });
            setTab('connected');
          }}
        />
      ) : (
        <ConnectedBotsPanel
          configs={configsQuery.data ?? []}
          loading={configsQuery.isLoading}
          error={configsQuery.error}
          canManage={canManage}
          workspaceId={workspaceId}
        />
      )}
    </div>
  );
}

function BotTypesPanel({
  types,
  loading,
  error,
  channels,
  canManage,
  workspaceId,
  onCreated,
}: {
  types: VkBotType[];
  loading: boolean;
  error: unknown;
  channels: Channel[];
  canManage: boolean;
  workspaceId: string;
  onCreated: () => void;
}) {
  const [selected, setSelected] = useState<string>('first_comment');
  const [channelId, setChannelId] = useState('');
  const [commentText, setCommentText] = useState('Спасибо, что вы с нами!');
  const selectedType = types.find((item) => item.id === selected) ?? types[0];

  const createMutation = useMutation({
    mutationFn: () =>
      createBotConfig({
        workspaceId,
        channelId,
        botType: selectedType?.id ?? selected,
        enabled: true,
        config:
          selectedType?.id === 'first_comment'
            ? { ...(selectedType.defaultConfig ?? {}), text: commentText }
            : selectedType?.defaultConfig,
      }),
    onSuccess: onCreated,
  });

  if (loading) {
    return <Skeleton className="h-40 w-full" />;
  }
  if (error) {
    return <EmptyState title="Не удалось загрузить виды ботов" description={getErrorMessage(error)} />;
  }

  return (
    <div className="grid gap-4 lg:grid-cols-[minmax(0,1.4fr)_minmax(16rem,0.8fr)]">
      <div className="space-y-2" data-testid="bots-types-list">
        {types.map((item) => {
          const active = (selectedType?.id ?? selected) === item.id;
          return (
            <label
              key={item.id}
              className={`flex cursor-pointer gap-3 rounded-lg border p-3 ${
                active ? 'border-primary bg-primary/5' : 'border-border bg-card'
              }`}
              data-testid={`bots-type-${item.id}`}
            >
              <input
                type="radio"
                name="bot-type"
                className="mt-1"
                checked={active}
                onChange={() => setSelected(item.id)}
              />
              <span className="min-w-0 flex-1">
                <span className="flex flex-wrap items-center gap-2">
                  <span className="font-medium text-foreground">{item.title}</span>
                  {item.keyboardBadge ? <Badge variant="draft">кнопки</Badge> : null}
                  {item.combinable ? <Badge variant="draft">совмещается</Badge> : null}
                </span>
                <span className="mt-1 block text-sm text-muted-foreground">{item.description}</span>
              </span>
            </label>
          );
        })}
      </div>
      <div className="h-fit space-y-3 rounded-lg border border-border bg-card p-4">
        <p className="text-sm font-medium">Подключить к сообществу</p>
        <label className="block text-sm">
          Сообщество VK
          <select
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2"
            data-testid="bots-channel-select"
            value={channelId}
            onChange={(event) => setChannelId(event.target.value)}
          >
            <option value="">Выберите сообщество</option>
            {channels.map((channel) => (
              <option key={channel.id} value={channel.id}>
                {channel.title}
              </option>
            ))}
          </select>
        </label>
        {selectedType?.id === 'first_comment' ? (
          <label className="block text-sm">
            Текст первого комментария
            <textarea
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2"
              rows={3}
              value={commentText}
              onChange={(event) => setCommentText(event.target.value)}
            />
          </label>
        ) : null}
        {canManage ? (
          <Button
            type="button"
            data-testid="bots-add-community"
            disabled={!channelId || createMutation.isPending}
            onClick={() => createMutation.mutate()}
          >
            Добавить сообщество
          </Button>
        ) : (
          <p className="text-sm text-muted-foreground">Недостаточно прав для подключения бота.</p>
        )}
        {createMutation.error ? (
          <p className="text-sm text-destructive">{getErrorMessage(createMutation.error)}</p>
        ) : null}
      </div>
    </div>
  );
}

function ConnectedBotsPanel({
  configs,
  loading,
  error,
  canManage,
  workspaceId,
}: {
  configs: VkBotConfig[];
  loading: boolean;
  error: unknown;
  canManage: boolean;
  workspaceId: string;
}) {
  const queryClient = useQueryClient();
  const [openLogsId, setOpenLogsId] = useState<string | null>(null);
  const [previewId, setPreviewId] = useState<string | null>(null);
  const [editId, setEditId] = useState<string | null>(null);
  const [editText, setEditText] = useState('');

  const logsQuery = useQuery({
    queryKey: queryKeys.bots.logs(workspaceId, openLogsId ?? ''),
    queryFn: () => listBotLogs(openLogsId!),
    enabled: Boolean(openLogsId),
  });

  const invalidate = () =>
    queryClient.invalidateQueries({ queryKey: queryKeys.bots.configs(workspaceId) });

  const toggleMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) => patchBotConfig(id, { enabled }),
    onSuccess: invalidate,
  });
  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteBotConfig(id),
    onSuccess: invalidate,
  });
  const saveMutation = useMutation({
    mutationFn: ({ id, config }: { id: string; config: Record<string, unknown> }) =>
      patchBotConfig(id, { config }),
    onSuccess: () => {
      setEditId(null);
      void invalidate();
    },
  });

  if (loading) {
    return <Skeleton className="h-40 w-full" />;
  }
  if (error) {
    return <EmptyState title="Не удалось загрузить ботов" description={getErrorMessage(error)} />;
  }
  if (configs.length === 0) {
    return (
      <EmptyState
        title="Подключённых сообществ пока нет"
        description="Выберите вид бота и нажмите «Добавить сообщество»."
      />
    );
  }

  return (
    <div className="space-y-3" data-testid="bots-connected-list">
      {configs.map((config) => (
        <article
          key={config.id}
          className="rounded-lg border border-border bg-card p-4"
          data-testid={`bots-config-${config.id}`}
        >
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <p className="font-medium text-foreground">{config.botTitle}</p>
              <p className="text-sm text-muted-foreground">{config.channelTitle ?? config.channelId}</p>
            </div>
            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                checked={config.enabled}
                disabled={!canManage || toggleMutation.isPending}
                data-testid={`bots-toggle-${config.id}`}
                onChange={(event) =>
                  toggleMutation.mutate({ id: config.id, enabled: event.target.checked })
                }
              />
              {config.enabled ? 'Включён' : 'Выключен'}
            </label>
          </div>
          {config.lastError ? (
            <p className="mt-2 text-sm text-destructive">Последняя ошибка: {config.lastError}</p>
          ) : null}
          {config.webhookUrl ? (
            <p className="mt-2 break-all text-xs text-muted-foreground">Callback: {config.webhookUrl}</p>
          ) : null}
          <div className="mt-3 flex flex-wrap gap-2">
            <Button
              type="button"
              variant="outline"
              data-testid={`bots-preview-${config.id}`}
              onClick={() => setPreviewId(previewId === config.id ? null : config.id)}
            >
              Проверить
            </Button>
            {canManage ? (
              <Button
                type="button"
                variant="outline"
                data-testid={`bots-edit-${config.id}`}
                onClick={() => {
                  setEditId(config.id);
                  setEditText(String(config.config.text ?? config.config.systemPrompt ?? ''));
                }}
              >
                Настройки
              </Button>
            ) : null}
            <Button
              type="button"
              variant="outline"
              data-testid={`bots-logs-${config.id}`}
              onClick={() => setOpenLogsId(openLogsId === config.id ? null : config.id)}
            >
              Журнал
            </Button>
            {canManage ? (
              <Button
                type="button"
                variant="outline"
                data-testid={`bots-delete-${config.id}`}
                onClick={() => deleteMutation.mutate(config.id)}
              >
                Удалить
              </Button>
            ) : null}
          </div>
          {previewId === config.id ? (
            <p className="mt-3 rounded-md bg-muted p-3 text-sm" data-testid={`bots-preview-text-${config.id}`}>
              {previewText(config)}
            </p>
          ) : null}
          {editId === config.id ? (
            <div className="mt-3 space-y-2">
              <textarea
                className="w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
                rows={3}
                value={editText}
                onChange={(event) => setEditText(event.target.value)}
              />
              <Button
                type="button"
                onClick={() =>
                  saveMutation.mutate({
                    id: config.id,
                    config: {
                      ...config.config,
                      ...(config.botType === 'ai_assistant'
                        ? { systemPrompt: editText }
                        : { text: editText }),
                    },
                  })
                }
              >
                Сохранить
              </Button>
            </div>
          ) : null}
          {openLogsId === config.id ? (
            <ul className="mt-3 space-y-1 text-sm" data-testid={`bots-log-list-${config.id}`}>
              {(logsQuery.data ?? []).map((entry) => (
                <li key={entry.id}>
                  {entry.status}: {entry.eventType} {entry.message ?? ''}
                </li>
              ))}
              {logsQuery.data?.length === 0 ? <li>Событий пока нет</li> : null}
            </ul>
          ) : null}
        </article>
      ))}
    </div>
  );
}

function previewText(config: VkBotConfig): string {
  switch (config.botType) {
    case 'first_comment':
      return `Бот оставит комментарий: ${String(config.config.text ?? 'Спасибо, что вы с нами!')}`;
    case 'wikipedia':
      return 'Команда /wiki Байкал вернёт краткую справку из русской Википедии.';
    case 'weather_bot':
      return 'Команда /weather Казань вернёт текущую погоду.';
    case 'fact_bot':
      return 'Команда /fact вернёт случайный факт из встроенной базы.';
    case 'meme_bot':
      return 'Кнопка «Хочу мем» пришлёт случайный мем из сообществ-доноров.';
    case 'anon_chat':
      return 'Пользователь выбирает пол, нажимает Начать, команда !кнопкистоп скрывает клавиатуру.';
    default:
      return `${config.botTitle} готов принимать события Callback API.`;
  }
}
