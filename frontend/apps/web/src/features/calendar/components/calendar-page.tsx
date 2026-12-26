'use client';

import {
  Button,
  EmptyState,
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
  Skeleton,
  Tabs,
  TabsList,
  TabsTrigger,
  toast,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CalendarPlus, ChevronLeft, ChevronRight, ShieldOff } from 'lucide-react';
import dynamic from 'next/dynamic';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useTranslations } from 'next-intl';
import { useEffect, useMemo, useState } from 'react';

import { listChannels } from '@/features/channels/api/channels-api';
import { GroupPicker } from '@/features/channels/components/group-picker';
import { getPost } from '@/features/posts/api/posts-api';
import { POST_STATUS_OPTIONS } from '@/features/posts/model/filters';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { moveCalendarItem } from '../api/calendar-api';
import { useCalendarItems } from '../hooks/use-calendar-items';
import { dayKey, formatRangeLabel, rangeForView, shiftAnchor, type CalendarViewMode } from '../model/date-range';
import { resolveMoveChoice, type MoveConfirmChoice, type PendingMove } from '../model/dnd';
import {
  applyAdFilter,
  applyClientSearch,
  calendarItemAt,
  emptyCalendarFilters,
  type CalendarFiltersState,
} from '../model/filters';
import { CalendarLegend } from './calendar-legend';
import { DayDetailsDialog } from './day-details-dialog';
import { MoveConfirmDialog } from './move-confirm-dialog';

const CalendarBoard = dynamic(
  () => import('./calendar-board').then((mod) => ({ default: mod.CalendarBoard })),
  {
    ssr: false,
    loading: () => (
      <div className="space-y-2" data-testid="calendar-board-loading">
        <Skeleton className="h-8 w-full" />
        <Skeleton className="h-96 w-full" />
      </div>
    ),
  },
);

const NETWORK_OPTIONS = ['vk', 'tg', 'ok', 'max', 'rutube'] as const;

type CalendarPageProps = {
  workspaceId: string;
};

function usePreferredDefaultMode(): CalendarViewMode {
  const [mode, setMode] = useState<CalendarViewMode>('month');

  useEffect(() => {
    const media = window.matchMedia('(max-width: 767px)');
    const sync = () => setMode(media.matches ? 'day' : 'month');
    sync();
    media.addEventListener('change', sync);
    return () => media.removeEventListener('change', sync);
  }, []);

  return mode;
}

export function CalendarPage({ workspaceId }: CalendarPageProps) {
  const t = useTranslations('calendar');
  const router = useRouter();
  const queryClient = useQueryClient();
  const canView = useCan('calendar.view', workspaceId);
  const canMove = useCan('calendar.move', workspaceId);

  const preferredMode = usePreferredDefaultMode();
  const [mode, setMode] = useState<CalendarViewMode | null>(null);
  const viewMode = mode ?? preferredMode;

  const [anchor, setAnchor] = useState(() => new Date());
  const [filters, setFilters] = useState<CalendarFiltersState>(emptyCalendarFilters);
  const [pending, setPending] = useState<PendingMove | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [selectedDay, setSelectedDay] = useState<string | null>(null);

  const range = useMemo(() => rangeForView(anchor, viewMode), [anchor, viewMode]);

  const groupsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId }),
    enabled: canView,
  });
  const groups = useMemo(
    () =>
      (groupsQuery.data?.items ?? []).filter(
        (group) =>
          group.id &&
          group.type !== 'profile' &&
          (!filters.network || filters.network === group.network) &&
          (!filters.projectId || filters.projectId === group.projectId),
      ),
    [groupsQuery.data, filters.network, filters.projectId],
  );
  const channelTitlesById = useMemo(() => {
    const map = new Map<string, string>();
    for (const channel of groupsQuery.data?.items ?? []) {
      if (!channel.id) continue;
      const title = channel.title || channel.username || channel.externalId;
      if (title) map.set(channel.id, title);
    }
    return map;
  }, [groupsQuery.data]);
  const [restored, setRestored] = useState('');
  useEffect(() => {
    const restore = () => {
      const channelId = new URLSearchParams(window.location.search).get('channelId') || undefined;
      setFilters({ channelId });
      setRestored(workspaceId);
    };
    restore();
    window.addEventListener('popstate', restore);
    return () => window.removeEventListener('popstate', restore);
  }, [workspaceId]);

  function selectGroup(id?: string) {
    const url = new URL(window.location.href);
    if (id) url.searchParams.set('channelId', id);
    else url.searchParams.delete('channelId');
    window.history.replaceState(null, '', url);
    setFilters((current) => ({ ...current, channelId: id }));
  }

  const unavailable = Boolean(filters.channelId && !groups.some((g) => g.id === filters.channelId));
  const itemsQuery = useCalendarItems({
    workspaceId,
    from: range.from,
    to: range.to,
    projectId: filters.projectId,
    channelId: filters.channelId,
    authorId: filters.authorId,
    network: filters.network,
    status: filters.status,
    contentKind: filters.contentKind,
    ad: filters.adKind === 'ad' ? true : filters.adKind === 'regular' ? false : undefined,
    enabled: canView && restored === workspaceId && !unavailable,
  });

  const items = useMemo(
    () => applyAdFilter(applyClientSearch(itemsQuery.data ?? [], filters.q), filters.adKind),
    [itemsQuery.data, filters.q, filters.adKind],
  );
  const selectedDayItems = useMemo(() => {
    if (!selectedDay) return [];
    return items.filter((item) => {
      const at = calendarItemAt(item);
      return Boolean(at && dayKey(at) === selectedDay);
    });
  }, [items, selectedDay]);

  const openItem = (id: string) => {
    setSelectedId(id);
    setSelectedDay(null);
    const query = filters.channelId ? '?channelId=' + encodeURIComponent(filters.channelId) : '';
    router.push(`/app/${workspaceId}/posts/${id}${query}`);
  };

  const moveMutation = useMutation({
    mutationFn: async (choice: MoveConfirmChoice) => {
      if (!pending) return null;
      const resolved = resolveMoveChoice(pending, choice);
      if (!resolved) return null;
      const post = await getPost(pending.postId);
      return moveCalendarItem(pending.postId, {
        scheduledAt: resolved.scheduledAt,
        version: post.version ?? pending.version,
      });
    },
    onSuccess: async (result) => {
      if (!result) {
        setPending(null);
        return;
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.calendar.all(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.posts.all(workspaceId) }),
      ]);
      toast({ title: t('move.successTitle') });
      setPending(null);
    },
    onError: (error: Error) => {
      toast({
        title: t('move.errorTitle'),
        description: error.message,
        variant: 'destructive',
      });
    },
  });

  const handleMoveRequest = async (next: PendingMove) => {
    try {
      const post = await getPost(next.postId);
      setPending({
        ...next,
        version: post.version ?? 0,
        recurrence: Boolean(post.recurrence),
        title: post.title ?? next.title,
      });
    } catch {
      setPending(next);
    }
  };

  const handleChoice = (choice: MoveConfirmChoice) => {
    if (choice === 'cancel') {
      setPending(null);
      return;
    }
    moveMutation.mutate(choice);
  };

  if (!canView) {
    return (
      <EmptyState
        icon={<ShieldOff className="h-6 w-6" aria-hidden />}
        title={t('forbiddenTitle')}
        description={t('forbiddenBody')}
        data-testid="calendar-forbidden"
      />
    );
  }

  const createHref = `/app/${workspaceId}/posts/new?scheduledAt=${encodeURIComponent(range.anchor.toISOString())}`;

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-4" data-testid="calendar-page">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        <Button asChild>
          <Link href={createHref} data-testid="calendar-create-post">
            <CalendarPlus aria-hidden />
            {t('createPost')}
          </Link>
        </Button>
      </header>

      <div className="flex flex-wrap items-center gap-2">
        <Tabs value={viewMode} onValueChange={(value: string) => setMode(value as CalendarViewMode)}>
          <TabsList>
            <TabsTrigger value="month">{t('views.month')}</TabsTrigger>
            <TabsTrigger value="week">{t('views.week')}</TabsTrigger>
            <TabsTrigger value="day">{t('views.day')}</TabsTrigger>
          </TabsList>
        </Tabs>

        <div className="flex items-center gap-1">
          <Button
            type="button"
            variant="outline"
            size="icon"
            aria-label={t('nav.prev')}
            onClick={() => setAnchor((current) => shiftAnchor(current, viewMode, -1))}
          >
            <ChevronLeft aria-hidden />
          </Button>
          <Button type="button" variant="outline" size="sm" onClick={() => setAnchor(new Date())}>
            {t('nav.today')}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="icon"
            aria-label={t('nav.next')}
            onClick={() => setAnchor((current) => shiftAnchor(current, viewMode, 1))}
          >
            <ChevronRight aria-hidden />
          </Button>
        </div>

        <p className="min-w-[10rem] text-sm font-medium capitalize">{formatRangeLabel(anchor, viewMode)}</p>

        <Tabs
          value={filters.contentKind ?? 'all'}
          onValueChange={(value: string) =>
            setFilters((current) => ({
              ...current,
              contentKind: value === 'all' ? undefined : (value as 'post' | 'story'),
            }))
          }
        >
          <TabsList aria-label={t('filters.contentKind')} data-testid="calendar-filter-content-kind">
            <TabsTrigger value="all">{t('filters.allKinds')}</TabsTrigger>
            <TabsTrigger value="post">{t('filters.posts')}</TabsTrigger>
            <TabsTrigger value="story">{t('filters.stories')}</TabsTrigger>
          </TabsList>
        </Tabs>

        <div className="ml-auto flex flex-wrap items-center gap-2">
          <Select
            value={filters.status ?? 'all'}
            onValueChange={(value: string) =>
              setFilters((current) => ({
                ...current,
                status: value === 'all' ? undefined : value,
              }))
            }
          >
            <SelectTrigger className="w-[160px]" aria-label={t('filters.status')}>
              <SelectValue placeholder={t('filters.status')} />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">{t('filters.allStatuses')}</SelectItem>
              {POST_STATUS_OPTIONS.map((status) => (
                <SelectItem key={status} value={status}>
                  {t(`status.${status}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>

          <GroupPicker
            groups={groups}
            selected={filters.channelId ? [filters.channelId] : []}
            onChange={([id]) => selectGroup(id)}
          />
          <Select
            value={filters.network ?? 'all'}
            onValueChange={(value: string) => {
              const network = value === 'all' ? undefined : value;
              if (
                filters.channelId &&
                network &&
                !groups.some((g) => g.id === filters.channelId && g.network === network)
              ) {
                selectGroup();
                toast({ title: 'Выбрана другая сеть. Фильтр группы сброшен' });
              }
              setFilters((current) => ({ ...current, network }));
            }}
          >
            <SelectTrigger className="w-[140px]" aria-label={t('filters.network')}>
              <SelectValue placeholder={t('filters.network')} />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">{t('filters.allNetworks')}</SelectItem>
              {NETWORK_OPTIONS.map((network) => (
                <SelectItem key={network} value={network}>
                  {t(`networks.${network}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>

          <Select
            value={filters.adKind ?? 'all'}
            onValueChange={(value: string) =>
              setFilters((current) => ({
                ...current,
                adKind: value === 'all' ? undefined : (value as 'ad' | 'regular'),
              }))
            }
          >
            <SelectTrigger
              className="w-[170px]"
              aria-label={t('filters.adKind')}
              data-testid="calendar-filter-ad-kind"
            >
              <SelectValue placeholder={t('filters.adKind')} />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">{t('filters.allPosts')}</SelectItem>
              <SelectItem value="ad">{t('filters.adPosts')}</SelectItem>
              <SelectItem value="regular">{t('filters.regularPosts')}</SelectItem>
            </SelectContent>
          </Select>
        </div>
      </div>

      <CalendarLegend />

      {groupsQuery.isError && (
        <Button variant="outline" onClick={() => groupsQuery.refetch()}>
          Не удалось загрузить группы. Повторить
        </Button>
      )}
      {unavailable && !groupsQuery.isLoading ? (
        <EmptyState
          title="Группа недоступна"
          action={<Button onClick={() => selectGroup()}>Сбросить фильтр</Button>}
        />
      ) : itemsQuery.isLoading || restored !== workspaceId || unavailable ? (
        <div className="space-y-2" data-testid="calendar-loading">
          <Skeleton className="h-8 w-48" />
          <Skeleton className="h-96 w-full" />
        </div>
      ) : itemsQuery.isError ? (
        <EmptyState
          title={t('errorTitle')}
          description={t('errorBody')}
          action={
            <Button type="button" variant="outline" onClick={() => itemsQuery.refetch()}>
              {t('retry')}
            </Button>
          }
        />
      ) : filters.channelId && !items.length ? (
        <EmptyState
          title="В этой группе нет публикаций за выбранный период"
          action={<Button onClick={() => selectGroup()}>Показать все группы</Button>}
        />
      ) : (
        <CalendarBoard
          items={items}
          mode={viewMode}
          anchor={anchor}
          canMove={canMove}
          channelTitlesById={channelTitlesById}
          onMoveRequest={handleMoveRequest}
          onEventClick={openItem}
          onDayOpen={setSelectedDay}
          selectedId={selectedId}
        />
      )}

      <DayDetailsDialog
        dayKey={selectedDay}
        items={selectedDayItems}
        channelTitlesById={channelTitlesById}
        onOpenChange={(open) => {
          if (!open) setSelectedDay(null);
        }}
        onEventClick={openItem}
      />

      <MoveConfirmDialog
        pending={pending}
        open={Boolean(pending)}
        busy={moveMutation.isPending}
        onChoice={handleChoice}
      />
    </div>
  );
}
