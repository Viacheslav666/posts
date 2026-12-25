'use client';

import type { Channel } from '@posts/api-client';
import {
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
import {
  BarChart3,
  Cake,
  CalendarDays,
  Clapperboard,
  CloudSun,
  HelpCircle,
  Image as ImageIcon,
  Leaf,
  Lightbulb,
  Quote,
  Rss,
  Smile,
  Sparkles,
  Braces,
} from 'lucide-react';
import { useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  createAutopubRules,
  listAutopubModules,
  previewAutopubModule,
  type AutopubModule,
  type AutopubPreview,
} from '../api/autopub-api';
import { AUTOPUB_CONFIG_FIELDS } from '../model/modules';

const ICONS: Record<string, typeof CloudSun> = {
  weather: CloudSun,
  birthdays: Cake,
  rss: Rss,
  facts: Lightbulb,
  holidays: CalendarDays,
  horoscope: Sparkles,
  movies: Clapperboard,
  wisdom: Quote,
  questions: HelpCircle,
  memes: Smile,
  omens: Leaf,
  stats: BarChart3,
  random_album_photo: ImageIcon,
  json: Braces,
};

type ModulesPageProps = {
  workspaceId: string;
};

export function AutopubModulesPage({ workspaceId }: ModulesPageProps) {
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const queryClient = useQueryClient();
  const [connectModule, setConnectModule] = useState<AutopubModule | null>(null);
  const [preview, setPreview] = useState<{ module: AutopubModule; data: AutopubPreview } | null>(null);
  const [selectedChannels, setSelectedChannels] = useState<string[]>([]);
  const [scheduleTime, setScheduleTime] = useState('09:00');
  const [timezone, setTimezone] = useState('Europe/Moscow');
  const [config, setConfig] = useState<Record<string, string>>({});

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
    () =>
      (channelsQuery.data?.items ?? []).filter(
        (channel) => channel.network === 'vk' && channel.status === 'active',
      ),
    [channelsQuery.data?.items],
  );

  const previewMutation = useMutation({
    mutationFn: (module: AutopubModule) =>
      previewAutopubModule(module.type, { workspaceId, config: module.configSchema }),
    onSuccess: (data, module) => setPreview({ module, data }),
  });

  const connectMutation = useMutation({
    mutationFn: () => {
      if (!connectModule) throw new Error('Модуль не выбран');
      const parsed: Record<string, unknown> = { ...connectModule.configSchema, ...config };
      if (parsed.count) parsed.count = Number(parsed.count);
      if (parsed.withPoll) parsed.withPoll = String(parsed.withPoll) !== 'false';
      return createAutopubRules({
        workspaceId,
        channelIds: selectedChannels,
        moduleType: connectModule.type,
        scheduleType: 'daily',
        scheduleTime,
        scheduleTimezone: timezone,
        config: parsed,
      });
    },
    onSuccess: async () => {
      setConnectModule(null);
      await queryClient.invalidateQueries({ queryKey: queryKeys.autopub.all(workspaceId) });
    },
  });

  if (!canView) {
    return (
      <EmptyState
        title="Недостаточно прав"
        description="Автопубликации доступны участникам с правом просмотра автоматизаций."
      />
    );
  }

  if (modulesQuery.isError) {
    return (
      <EmptyState
        role="alert"
        title="Не удалось загрузить модули"
        description={getErrorMessage(modulesQuery.error)}
        action={
          <Button type="button" variant="outline" onClick={() => void modulesQuery.refetch()}>
            Повторить
          </Button>
        }
      />
    );
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">Автопубликации</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Выберите модуль, подключите сообщества VK и задайте расписание. Пример показывает, как будет выглядеть пост.
        </p>
      </div>

      {modulesQuery.isLoading ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {Array.from({ length: 6 }).map((_, index) => (
            <Skeleton key={index} className="h-44 rounded-xl" />
          ))}
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3" data-testid="autopub-modules-grid">
          {(modulesQuery.data ?? []).map((module) => {
            const Icon = ICONS[module.type] ?? Sparkles;
            return (
              <article
                key={module.type}
                className="flex flex-col rounded-xl border border-border bg-card p-4 shadow-sm"
                data-testid={`autopub-module-${module.type}`}
              >
                <div className="mb-3 flex items-start gap-3">
                  <span className="rounded-lg bg-muted p-2">
                    <Icon className="h-5 w-5" aria-hidden />
                  </span>
                  <div>
                    <h2 className="font-medium">{module.title}</h2>
                    <p className="mt-1 text-sm text-muted-foreground">{module.description}</p>
                  </div>
                </div>
                <div className="mt-auto flex gap-2">
                  <Button
                    type="button"
                    disabled={!canManage}
                    onClick={() => {
                      setConnectModule(module);
                      setSelectedChannels(vkChannels[0]?.id ? [vkChannels[0].id] : []);
                      const next: Record<string, string> = {};
                      for (const [key, value] of Object.entries(module.configSchema ?? {})) {
                        next[key] = String(value ?? '');
                      }
                      setConfig(next);
                    }}
                  >
                    Подключить
                  </Button>
                  <Button
                    type="button"
                    variant="outline"
                    onClick={() => previewMutation.mutate(module)}
                    disabled={previewMutation.isPending}
                  >
                    Пример
                  </Button>
                </div>
              </article>
            );
          })}
        </div>
      )}

      <Dialog open={Boolean(connectModule)} onOpenChange={(open) => !open && setConnectModule(null)}>
        <DialogContent className="max-h-[90vh] overflow-y-auto">
          <DialogHeader>
            <DialogTitle>Подключить модуль {connectModule?.title}</DialogTitle>
            <DialogDescription>
              Выберите сообщества VK, время публикации и настройки модуля.
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-4">
            <fieldset className="space-y-2">
              <legend className="text-sm font-medium">Сообщества</legend>
              {vkChannels.length === 0 ? (
                <p className="text-sm text-muted-foreground">Сначала подключите сообщество VK в разделе Группы.</p>
              ) : (
                vkChannels.map((channel: Channel) => (
                  <label key={channel.id} className="flex items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      checked={selectedChannels.includes(channel.id ?? '')}
                      onChange={(event) => {
                        const id = channel.id ?? '';
                        setSelectedChannels((current) =>
                          event.target.checked ? [...current, id] : current.filter((item) => item !== id),
                        );
                      }}
                    />
                    {channel.title}
                  </label>
                ))
              )}
            </fieldset>
            <label className="block space-y-1 text-sm">
              Время
              <Input value={scheduleTime} onChange={(event) => setScheduleTime(event.target.value)} />
            </label>
            <label className="block space-y-1 text-sm">
              Часовой пояс
              <Input value={timezone} onChange={(event) => setTimezone(event.target.value)} />
            </label>
            {(AUTOPUB_CONFIG_FIELDS[connectModule?.type ?? ''] ?? []).map((field) => (
              <label key={field.key} className="block space-y-1 text-sm">
                {field.label}
                <Input
                  value={config[field.key] ?? ''}
                  placeholder={field.placeholder}
                  onChange={(event) => setConfig((current) => ({ ...current, [field.key]: event.target.value }))}
                />
              </label>
            ))}
            {connectMutation.isError ? (
              <p className="text-sm text-destructive">{getErrorMessage(connectMutation.error)}</p>
            ) : null}
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setConnectModule(null)}>
              Отмена
            </Button>
            <Button
              type="button"
              disabled={!canManage || selectedChannels.length === 0 || connectMutation.isPending}
              onClick={() => connectMutation.mutate()}
            >
              Сохранить
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={Boolean(preview)} onOpenChange={(open) => !open && setPreview(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Пример: {preview?.module.title}</DialogTitle>
            <DialogDescription>Так может выглядеть публикация этого модуля.</DialogDescription>
          </DialogHeader>
          <pre className="whitespace-pre-wrap rounded-lg bg-muted p-3 text-sm">{preview?.data.text}</pre>
          {preview?.data.poll?.question ? (
            <p className="text-sm text-muted-foreground">Опрос: {preview.data.poll.question}</p>
          ) : null}
        </DialogContent>
      </Dialog>
    </div>
  );
}
