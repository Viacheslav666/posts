'use client';

import type { Channel } from '@posts/api-client';
import {
  Button,
  ConfirmActionDialog,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  Input,
  Skeleton,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Trophy } from 'lucide-react';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useEffect, useMemo, useState } from 'react';

import { CommunityPicker } from '@/components/channels/community-picker';
import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  createContest,
  deleteContest,
  listContests,
  patchContest,
  pickContestWinner,
  type Contest,
  type PickWinnerResponse,
} from '../api/contests-api';
import {
  CONTEST_SUBTITLE,
  CORE_MECHANICS,
  CURRENT_BANNERS,
  THEME_PRESETS,
  mechanicById,
  type CatalogBanner,
  type CatalogMechanic,
} from '../model/catalog';

type ContestsPageProps = {
  workspaceId: string;
};

type ConnectDraft = {
  contestType: string;
  themePreset?: string;
  title: string;
};

export function ContestsPage({ workspaceId }: ContestsPageProps) {
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const searchTab = searchParams.get('tab') === 'mine' ? 'mine' : 'catalog';
  const [tab, setTabState] = useState(searchTab);

  useEffect(() => {
    setTabState(searchTab);
  }, [searchTab]);

  const setTab = (next: string) => {
    const value = next === 'mine' ? 'mine' : 'catalog';
    setTabState(value);
    const params = new URLSearchParams(searchParams.toString());
    params.set('tab', value);
    router.replace(`${pathname}?${params.toString()}`, { scroll: false });
  };
  const [example, setExample] = useState<CatalogMechanic | null>(null);
  const [draft, setDraft] = useState<ConnectDraft | null>(null);
  const queryClient = useQueryClient();

  const contestsQuery = useQuery({
    queryKey: queryKeys.contests.list(workspaceId),
    queryFn: () => listContests(workspaceId),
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
      <EmptyState
        icon={<Trophy className="h-6 w-6" aria-hidden />}
        title="Нет доступа"
        description="Недостаточно прав для просмотра конкурсов."
      />
    );
  }

  if (contestsQuery.isError || channelsQuery.isError) {
    return (
      <EmptyState
        role="alert"
        title="Не удалось загрузить конкурсы"
        description={getErrorMessage(contestsQuery.error ?? channelsQuery.error)}
        action={
          <Button type="button" variant="outline" onClick={() => void contestsQuery.refetch()}>
            Повторить
          </Button>
        }
      />
    );
  }

  if (contestsQuery.isLoading || channelsQuery.isLoading) {
    return (
      <div className="space-y-4" data-testid="contests-loading">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  const contests = contestsQuery.data?.items ?? [];

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="contests-page">
      <header>
        <h1 className="text-2xl font-semibold">Конкурсы</h1>
        <p className="mt-1 text-sm text-muted-foreground">{CONTEST_SUBTITLE}</p>
      </header>

      <Tabs value={tab} onValueChange={setTab}>
        <TabsList>
          <TabsTrigger value="catalog" data-testid="contests-tab-catalog">
            Каталог конкурсов
          </TabsTrigger>
          <TabsTrigger value="mine" data-testid="contests-tab-mine">
            Мои конкурсы
          </TabsTrigger>
        </TabsList>

        <TabsContent value="catalog" className="space-y-8">
          <section className="space-y-3" data-testid="contests-current">
            <h2 className="text-lg font-medium">Актуальные конкурсы</h2>
            <div className="grid gap-3 md:grid-cols-3">
              {CURRENT_BANNERS.map((banner) => (
                <article
                  key={banner.id}
                  className="rounded-lg border border-border bg-card p-4"
                  data-testid={`contest-banner-${banner.id}`}
                >
                  <h3 className="font-medium">{banner.title}</h3>
                  <p className="mt-1 text-sm text-muted-foreground">{banner.description}</p>
                  {canManage ? (
                    <Button
                      type="button"
                      className="mt-3"
                      data-testid={`contest-connect-${banner.id}`}
                      onClick={() =>
                        setDraft({
                          contestType: banner.contestType,
                          themePreset: banner.themePreset,
                          title: banner.title,
                        })
                      }
                    >
                      Подключить
                    </Button>
                  ) : null}
                </article>
              ))}
            </div>
          </section>

          <section className="space-y-3" data-testid="contests-mechanics">
            <h2 className="text-lg font-medium">Все конкурсы</h2>
            <div className="grid gap-3 md:grid-cols-2">
              {CORE_MECHANICS.map((mechanic) => (
                <article
                  key={mechanic.id}
                  className="rounded-lg border border-border bg-card p-4"
                  data-testid={`contest-mechanic-${mechanic.id}`}
                >
                  <h3 className="font-medium">{mechanic.title}</h3>
                  <p className="mt-1 text-sm text-muted-foreground">{mechanic.description}</p>
                  <div className="mt-3 flex flex-wrap gap-2">
                    {canManage ? (
                      <Button
                        type="button"
                        data-testid={`contest-connect-${mechanic.id}`}
                        onClick={() =>
                          setDraft({
                            contestType: mechanic.id,
                            title: mechanic.title,
                          })
                        }
                      >
                        Подключить
                      </Button>
                    ) : null}
                    <Button
                      type="button"
                      variant="outline"
                      data-testid={`contest-example-${mechanic.id}`}
                      onClick={() => setExample(mechanic)}
                    >
                      Пример
                    </Button>
                  </div>
                </article>
              ))}
            </div>
          </section>

          <section className="space-y-3" data-testid="contests-themes">
            <h2 className="text-lg font-medium">Тематические конкурсы</h2>
            <div className="grid gap-3 md:grid-cols-3">
              {THEME_PRESETS.map((theme) => (
                <ThemeCard
                  key={theme.id}
                  theme={theme}
                  canManage={canManage}
                  onConnect={() =>
                    setDraft({
                      contestType: theme.contestType,
                      themePreset: theme.themePreset,
                      title: theme.title,
                    })
                  }
                />
              ))}
            </div>
          </section>

          {canManage ? <WinnerPickerPanel workspaceId={workspaceId} channels={vkChannels} /> : null}
        </TabsContent>

        <TabsContent value="mine">
          <MyContests
            contests={contests}
            channels={vkChannels}
            canManage={canManage}
            onChanged={() => queryClient.invalidateQueries({ queryKey: queryKeys.contests.all(workspaceId) })}
          />
        </TabsContent>
      </Tabs>

      <Dialog open={Boolean(example)} onOpenChange={(open) => !open && setExample(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{example?.title}</DialogTitle>
            <DialogDescription>{example?.example}</DialogDescription>
          </DialogHeader>
        </DialogContent>
      </Dialog>

      <ConnectDialog
        draft={draft}
        channels={vkChannels}
        workspaceId={workspaceId}
        onClose={() => setDraft(null)}
        onCreated={() => {
          setDraft(null);
          setTab('mine');
          void queryClient.invalidateQueries({ queryKey: queryKeys.contests.all(workspaceId) });
        }}
      />
    </div>
  );
}

function ThemeCard({
  theme,
  canManage,
  onConnect,
}: {
  theme: CatalogBanner;
  canManage: boolean;
  onConnect: () => void;
}) {
  return (
    <article className="rounded-lg border border-border bg-card p-4" data-testid={`contest-theme-${theme.id}`}>
      <h3 className="font-medium">{theme.title}</h3>
      <p className="mt-1 text-sm text-muted-foreground">{theme.description}</p>
      <p className="mt-2 text-xs text-muted-foreground">
        Механика: {mechanicById(theme.contestType)?.title ?? theme.contestType}
      </p>
      {canManage ? (
        <Button type="button" className="mt-3" data-testid={`contest-connect-${theme.id}`} onClick={onConnect}>
          Подключить
        </Button>
      ) : null}
    </article>
  );
}

function ConnectDialog({
  draft,
  channels,
  workspaceId,
  onClose,
  onCreated,
}: {
  draft: ConnectDraft | null;
  channels: Channel[];
  workspaceId: string;
  onClose: () => void;
  onCreated: () => void;
}) {
  const [channelId, setChannelId] = useState('');
  const [postId, setPostId] = useState('');
  const [title, setTitle] = useState('');
  const mutation = useMutation({
    mutationFn: () =>
      createContest({
        workspaceId,
        channelId: channelId || channels[0]?.id || '',
        contestType: draft?.contestType ?? 'roulette',
        themePreset: draft?.themePreset,
        title: title || draft?.title || 'Конкурс',
        postId: postId || undefined,
        requireSubscription: true,
      }),
    onSuccess: onCreated,
  });

  return (
    <Dialog
      open={Boolean(draft)}
      onOpenChange={(open) => {
        if (!open) onClose();
        if (open && draft) setTitle(draft.title);
      }}
    >
      <DialogContent data-testid="contest-connect-dialog">
        <DialogHeader>
          <DialogTitle>Подключить конкурс</DialogTitle>
          <DialogDescription>
            Укажите сообщество VK и номер записи. Участники будут играть в комментариях.
          </DialogDescription>
        </DialogHeader>
        <div className="space-y-3">
          <label className="block text-sm">
            Название
            <Input
              className="mt-1"
              value={title || draft?.title || ''}
              onChange={(event) => setTitle(event.target.value)}
              data-testid="contest-connect-title"
            />
          </label>
          <div className="block text-sm">
            <p className="mb-1">Сообщество</p>
            <CommunityPicker
              communities={channels}
              value={channelId || channels[0]?.id || ''}
              onChange={setChannelId}
              testId="contest-connect-channel"
            />
          </div>
          {draft?.contestType !== 'winner_picker' ? (
            <label className="block text-sm">
              Номер записи VK
              <Input
                className="mt-1"
                value={postId}
                onChange={(event) => setPostId(event.target.value)}
                placeholder="123"
                data-testid="contest-connect-post"
              />
            </label>
          ) : (
            <p className="text-sm text-muted-foreground">
              Для выбора победителя используйте форму розыгрыша ниже на вкладке каталога.
            </p>
          )}
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onClose}>
            Отмена
          </Button>
          <Button
            type="button"
            data-testid="contest-connect-submit"
            disabled={mutation.isPending || channels.length === 0}
            onClick={() => mutation.mutate()}
          >
            Сохранить
          </Button>
        </DialogFooter>
        {mutation.isError ? (
          <p className="text-sm text-destructive" role="alert">
            {getErrorMessage(mutation.error)}
          </p>
        ) : null}
      </DialogContent>
    </Dialog>
  );
}

function MyContests({
  contests,
  channels,
  canManage,
  onChanged,
}: {
  contests: Contest[];
  channels: Channel[];
  canManage: boolean;
  onChanged: () => void;
}) {
  const channelTitle = (id: string) => channels.find((channel) => channel.id === id)?.title ?? id;
  const [pendingDelete, setPendingDelete] = useState<Contest | null>(null);
  const toggle = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) => patchContest(id, { enabled }),
    onSuccess: onChanged,
  });
  const remove = useMutation({
    mutationFn: (id: string) => deleteContest(id),
    onSuccess: () => {
      setPendingDelete(null);
      onChanged();
    },
  });
  const rename = useMutation({
    mutationFn: ({ id, title }: { id: string; title: string }) => patchContest(id, { title }),
    onSuccess: onChanged,
  });

  if (contests.length === 0) {
    return (
      <EmptyState
        title="Пока нет конкурсов"
        description="Подключите механику из каталога, чтобы запустить конкурс в сообществе."
      />
    );
  }

  return (
    <div className="space-y-3" data-testid="contests-mine-list">
      {contests.map((contest) => (
        <article
          key={contest.id}
          className="rounded-lg border border-border bg-card p-4"
          data-testid={`contest-card-${contest.id}`}
        >
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h3 className="font-medium">{contest.title}</h3>
              <p className="text-sm text-muted-foreground">
                {mechanicById(contest.contestType)?.title ?? contest.contestType} · {channelTitle(contest.channelId)}
              </p>
            </div>
            <span className="text-sm">{contest.enabled ? 'Активен' : 'Завершён'}</span>
          </div>
          <dl className="mt-3 grid grid-cols-3 gap-2 text-sm">
            <div>
              <dt className="text-muted-foreground">Участники</dt>
              <dd data-testid={`contest-stat-participants-${contest.id}`}>{contest.stats.participants}</dd>
            </div>
            <div>
              <dt className="text-muted-foreground">Попытки</dt>
              <dd>{contest.stats.attempts}</dd>
            </div>
            <div>
              <dt className="text-muted-foreground">Призов осталось</dt>
              <dd>{contest.stats.prizesLeft}</dd>
            </div>
          </dl>
          {contest.winners.length > 0 ? (
            <div className="mt-3 text-sm" data-testid={`contest-winners-${contest.id}`}>
              <p className="font-medium">Победители</p>
              <ul className="mt-1 list-disc pl-5">
                {contest.winners.map((winner) => (
                  <li key={`${winner.vkUserId}-${winner.wonAt}`}>
                    id{winner.vkUserId}: {winner.prizeWon}
                  </li>
                ))}
              </ul>
            </div>
          ) : (
            <p className="mt-3 text-sm text-muted-foreground">Победителей пока нет.</p>
          )}
          {canManage ? (
            <div className="mt-3 flex flex-wrap gap-2">
              <Button
                type="button"
                variant="outline"
                data-testid={`contest-toggle-${contest.id}`}
                onClick={() => toggle.mutate({ id: contest.id, enabled: !contest.enabled })}
              >
                {contest.enabled ? 'Выключить' : 'Включить'}
              </Button>
              <Button
                type="button"
                variant="outline"
                data-testid={`contest-edit-${contest.id}`}
                onClick={() => {
                  const next = window.prompt('Новое название конкурса', contest.title);
                  if (next && next.trim()) {
                    rename.mutate({ id: contest.id, title: next.trim() });
                  }
                }}
              >
                Изменить
              </Button>
              <Button
                type="button"
                variant="outline"
                data-testid={`contest-delete-${contest.id}`}
                onClick={() => setPendingDelete(contest)}
              >
                Удалить
              </Button>
            </div>
          ) : null}
        </article>
      ))}
      <ConfirmActionDialog
        open={Boolean(pendingDelete)}
        onOpenChange={(open) => !open && setPendingDelete(null)}
        title="Удалить конкурс?"
        description="Конкурс будет удалён без возможности восстановления."
        confirmLabel="Удалить"
        cancelLabel="Отмена"
        busy={remove.isPending}
        testId="contest-delete-dialog"
        confirmTestId="contest-delete-confirm"
        onConfirm={() => {
          if (!pendingDelete) return;
          remove.mutate(pendingDelete.id);
        }}
      />
    </div>
  );
}

function WinnerPickerPanel({ workspaceId, channels }: { workspaceId: string; channels: Channel[] }) {
  const [channelId, setChannelId] = useState(channels[0]?.id ?? '');
  const [postUrl, setPostUrl] = useState('https://vk.com/wall-1_2');
  const [winnerCount, setWinnerCount] = useState(1);
  const [requireLike, setRequireLike] = useState(true);
  const [requireRepost, setRequireRepost] = useState(false);
  const [requireComment, setRequireComment] = useState(false);
  const [requireMember, setRequireMember] = useState(true);
  const [result, setResult] = useState<PickWinnerResponse | null>(null);
  const mutation = useMutation({
    mutationFn: () =>
      pickContestWinner({
        workspaceId,
        channelId: channelId || channels[0]?.id,
        postUrl,
        winnerCount,
        requireLike,
        requireRepost,
        requireComment,
        requireMember,
      }),
    onSuccess: setResult,
  });

  return (
    <section className="space-y-3 rounded-lg border border-border bg-card p-4" data-testid="contest-winner-picker">
      <h2 className="text-lg font-medium">Выбрать победителя конкурса VK</h2>
      <p className="text-sm text-muted-foreground">
        Укажите ссылку на пост, условия участия и число победителей. Протокол выбора сохраняется в ответе.
      </p>
      <div className="block text-sm">
        <p className="mb-1">Сообщество</p>
        <CommunityPicker
          communities={channels}
          value={channelId || channels[0]?.id || ''}
          onChange={setChannelId}
          testId="contest-pick-channel"
        />
      </div>
      <label className="block text-sm">
        Ссылка на пост VK
        <Input
          className="mt-1"
          value={postUrl}
          onChange={(event) => setPostUrl(event.target.value)}
          data-testid="contest-pick-url"
        />
      </label>
      <label className="block text-sm">
        Число победителей
        <Input
          className="mt-1"
          type="number"
          min={1}
          max={100}
          value={winnerCount}
          onChange={(event) => setWinnerCount(Number(event.target.value) || 1)}
          data-testid="contest-pick-count"
        />
      </label>
      <div className="flex flex-wrap gap-3 text-sm">
        <label className="flex items-center gap-2">
          <input type="checkbox" checked={requireLike} onChange={(event) => setRequireLike(event.target.checked)} />
          Лайк
        </label>
        <label className="flex items-center gap-2">
          <input
            type="checkbox"
            checked={requireRepost}
            onChange={(event) => setRequireRepost(event.target.checked)}
          />
          Репост
        </label>
        <label className="flex items-center gap-2">
          <input
            type="checkbox"
            checked={requireComment}
            onChange={(event) => setRequireComment(event.target.checked)}
          />
          Комментарий
        </label>
        <label className="flex items-center gap-2">
          <input
            type="checkbox"
            checked={requireMember}
            onChange={(event) => setRequireMember(event.target.checked)}
          />
          Подписка на группу
        </label>
      </div>
      <Button
        type="button"
        data-testid="contest-pick-submit"
        disabled={mutation.isPending}
        onClick={() => mutation.mutate()}
      >
        Выбрать победителей
      </Button>
      {mutation.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(mutation.error)}
        </p>
      ) : null}
      {result ? (
        <div className="text-sm" data-testid="contest-pick-result">
          <p>Победители: {result.winners.join(', ') || 'нет'}</p>
          <p>Участников после фильтров: {result.eligibleCount}</p>
          <p>Seed протокола: {result.protocol.seed}</p>
        </div>
      ) : null}
    </section>
  );
}
