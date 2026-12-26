'use client';

import type { Channel, Post } from '@posts/api-client';
import {
  Button,
  ChannelStatusBadge,
  EmptyState,
  PostStatusBadge,
  Skeleton,
  toast,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  CalendarClock,
  Inbox,
  Plus,
  Radio,
  Users,
} from 'lucide-react';
import Link from 'next/link';
import { useMemo } from 'react';
import { useTranslations } from 'next-intl';
import { format } from 'date-fns';
import { ru } from 'date-fns/locale';

import { getPostsAnalytics } from '@/features/analytics/api/analytics-api';
import { publishedPostsYearTotal } from '@/features/analytics/model/aggregate';
import { listChannels } from '@/features/channels/api/channels-api';
import { channelTypeLabel } from '@/features/channels/model/channel-type-label';
import { needsCommunityAttention } from '@/features/channels/model/vk-personal-page';
import { listIngestItems, listIngestRules } from '@/features/grabber/api/grabber-api';
import { OnboardingChecklist } from '@/features/onboarding/components/onboarding-checklist';
import { listPosts, retryPublication, listPostPublications } from '@/features/posts/api/posts-api';
import { postStatusLabelRu } from '@/features/posts/model/status-labels';
import { listProjects } from '@/features/workspace/api/workspace-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  DASHBOARD_FAILED_KEY,
  DASHBOARD_STORIES_KEY,
  DASHBOARD_UPCOMING_KEY,
  DASHBOARD_WINDOW_REFETCH_MS,
  failedWindow,
  upcomingWindow,
} from '../model/dashboard-windows';
import { countPosts, formatCount, summarizeCommunities } from '../model/dashboard-stats';

type DashboardPageProps = {
  workspaceId: string;
};

export function DashboardPage({ workspaceId }: DashboardPageProps) {
  const t = useTranslations('dashboard');
  const queryClient = useQueryClient();
  const { data: me } = useMe();
  const canPosts = useCan('posts.view', workspaceId);
  const canChannels = useCan('channels.view', workspaceId);
  const canAutomations = useCan('automations.view', workspaceId);
  const canAnalytics = useCan('analytics.view', workspaceId);
  const canRetry = useCan('posts.retry_publish', workspaceId);
  const canCreate = useCan('posts.create', workspaceId);
  const canManageChannels = useCan('channels.manage', workspaceId);
  const year = new Date().getFullYear();

  const upcomingQuery = useQuery({
    queryKey: queryKeys.posts.list(workspaceId, { ...DASHBOARD_UPCOMING_KEY }),
    queryFn: () => {
      const { from, to } = upcomingWindow();
      return listPosts({
        workspaceId,
        status: 'scheduled',
        contentKind: 'post',
        from,
        to,
        sort: 'scheduledAt_asc',
        limit: 5,
      });
    },
    enabled: canPosts,
    refetchInterval: DASHBOARD_WINDOW_REFETCH_MS,
  });

  const failedQuery = useQuery({
    queryKey: queryKeys.posts.list(workspaceId, { ...DASHBOARD_FAILED_KEY }),
    queryFn: () => {
      const { from, to } = failedWindow();
      return listPosts({
        workspaceId,
        status: 'failed',
        from,
        to,
        sort: 'updatedAt_desc',
        limit: 5,
      });
    },
    enabled: canPosts,
    refetchInterval: DASHBOARD_WINDOW_REFETCH_MS,
  });

  const storiesQuery = useQuery({
    queryKey: queryKeys.posts.list(workspaceId, { ...DASHBOARD_STORIES_KEY }),
    queryFn: () =>
      listPosts({
        workspaceId,
        contentKind: 'story',
        status: 'scheduled',
        sort: 'scheduledAt_asc',
        limit: 5,
      }),
    enabled: canPosts,
  });

  const scheduledCountQuery = useQuery({
    queryKey: queryKeys.posts.list(workspaceId, { dashboard: 'scheduled-count' }),
    queryFn: () => countPosts({ workspaceId, status: 'scheduled', contentKind: 'post' }),
    enabled: canPosts,
  });

  const publishedCountQuery = useQuery({
    queryKey: queryKeys.posts.list(workspaceId, { dashboard: 'published-count' }),
    queryFn: () => countPosts({ workspaceId, status: 'published', contentKind: 'post' }),
    enabled: canPosts && !canAnalytics,
  });

  const analyticsQuery = useQuery({
    queryKey: queryKeys.analytics.posts(workspaceId, year),
    queryFn: () => getPostsAnalytics(workspaceId, year),
    enabled: canAnalytics,
  });

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId, 'dashboard'),
    queryFn: () => listChannels({ workspaceId, limit: 50 }),
    enabled: canChannels,
  });

  const projectsQuery = useQuery({
    queryKey: queryKeys.projects.list(workspaceId),
    queryFn: () => listProjects(workspaceId),
    enabled: canAutomations,
  });
  const projectId = projectsQuery.data?.items?.[0]?.id;

  const rulesQuery = useQuery({
    queryKey: queryKeys.ingest.rules(workspaceId, projectId ?? '', { dashboard: true }),
    queryFn: () => listIngestRules({ workspaceId, projectId: projectId! }),
    enabled: canAutomations && Boolean(projectId),
  });
  const firstRuleId = rulesQuery.data?.items?.[0]?.id;

  const queueQuery = useQuery({
    queryKey: queryKeys.ingest.items(workspaceId, firstRuleId ?? '', {
      status: 'pending_moderation',
      dashboard: true,
    }),
    queryFn: () =>
      listIngestItems({
        ruleId: firstRuleId!,
        status: 'pending_moderation',
        limit: 5,
      }),
    enabled: canAutomations && Boolean(firstRuleId),
  });

  const channels = useMemo(() => channelsQuery.data?.items ?? [], [channelsQuery.data?.items]);
  const communityStats = useMemo(() => summarizeCommunities(channels), [channels]);

  const attentionChannels = useMemo(
    () => channels.filter((ch) => needsCommunityAttention(ch)),
    [channels],
  );

  const upcomingItems = useMemo(
    () => (upcomingQuery.data?.items ?? []).filter((post) => (post.contentKind ?? 'post') === 'post'),
    [upcomingQuery.data?.items],
  );

  const publishedValue = canAnalytics
    ? analyticsQuery.data
      ? publishedPostsYearTotal(analyticsQuery.data.months)
      : undefined
    : publishedCountQuery.data;

  const greetingName = me?.name?.trim();

  const retryMutation = useMutation({
    mutationFn: async (post: Post) => {
      const pubs = await listPostPublications(post.id!);
      const failedPub = pubs.items?.find(
        (p) => p.state === 'failed_retryable' || p.state === 'failed_permanent',
      );
      if (!failedPub?.id) {
        throw new Error('No failed publication');
      }
      return retryPublication(failedPub.id);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.posts.all(workspaceId) });
      toast({ title: t('failed.retrySuccess') });
    },
    onError: (error) => {
      toast({
        variant: 'destructive',
        title: t('failed.retryError'),
        description: getErrorMessage(error, t('failed.retryError')),
      });
    },
  });

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-8" data-testid="dashboard-page">
      <header className="space-y-2">
        <p className="text-sm font-medium text-primary">
          {greetingName ? t('greeting', { name: greetingName }) : t('greetingFallback')}
        </p>
        <h1 className="font-display text-3xl font-bold tracking-tight text-foreground">
          {t('title')}
        </h1>
        <p className="max-w-2xl text-muted-foreground">{t('description')}</p>
      </header>

      <OnboardingChecklist workspaceId={workspaceId} />

      <section aria-label={t('quickActions.title')} data-testid="dashboard-quick-actions">
        <h2 className="mb-3 text-lg font-semibold">{t('quickActions.title')}</h2>
        <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
          {canCreate ? (
            <QuickActionCard
              href={`/app/${workspaceId}/posts/new`}
              icon={<Plus className="h-5 w-5" aria-hidden />}
              title={t('quickActions.createPost')}
              hint={t('quickActions.createPostHint')}
            />
          ) : null}
          {canAutomations ? (
            <QuickActionCard
              href={`/app/${workspaceId}/automations/grabber`}
              icon={<Inbox className="h-5 w-5" aria-hidden />}
              title={t('quickActions.grabber')}
              hint={t('quickActions.grabberHint')}
            />
          ) : null}
          {canManageChannels ? (
            <QuickActionCard
              href={`/app/${workspaceId}/channels`}
              icon={<Radio className="h-5 w-5" aria-hidden />}
              title={t('quickActions.connectChannel')}
              hint={t('quickActions.connectChannelHint')}
            />
          ) : null}
          <QuickActionCard
            href={`/app/${workspaceId}/calendar`}
            icon={<CalendarClock className="h-5 w-5" aria-hidden />}
            title={t('quickActions.calendar')}
            hint={t('quickActions.calendarHint')}
          />
        </div>
      </section>

      <section aria-label={t('stats.title')} data-testid="dashboard-stats">
        <h2 className="mb-3 text-lg font-semibold">{t('stats.title')}</h2>
        <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
          <StatCard
            label={t('stats.communities')}
            value={canChannels ? (channelsQuery.isLoading ? undefined : communityStats.total) : undefined}
            hint={canChannels ? t('stats.communitiesHint') : t('stats.unavailable')}
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
            icon={<Users className="h-4 w-4" aria-hidden />}
          />
          <StatCard
            label={t('stats.pages')}
            value={canChannels ? (channelsQuery.isLoading ? undefined : communityStats.pages) : undefined}
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
          />
          <StatCard
            label={t('stats.groups')}
            value={canChannels ? (channelsQuery.isLoading ? undefined : communityStats.groups) : undefined}
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
          />
          <StatCard
            label={t('stats.channels')}
            value={
              canChannels ? (channelsQuery.isLoading ? undefined : communityStats.channelsAndChats) : undefined
            }
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
          />
          <StatCard
            label={t('stats.active')}
            value={canChannels ? (channelsQuery.isLoading ? undefined : communityStats.active) : undefined}
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
          />
          <StatCard
            label={t('stats.attention')}
            value={canChannels ? (channelsQuery.isLoading ? undefined : communityStats.attention) : undefined}
            loading={canChannels && channelsQuery.isLoading}
            error={canChannels && channelsQuery.isError}
            tone={communityStats.attention > 0 ? 'warning' : 'default'}
          />
          <StatCard
            label={t('stats.scheduled')}
            value={
              canPosts
                ? scheduledCountQuery.data
                  ? formatCount(scheduledCountQuery.data)
                  : undefined
                : undefined
            }
            loading={canPosts && scheduledCountQuery.isLoading}
            error={canPosts && scheduledCountQuery.isError}
          />
          <StatCard
            label={t('stats.published')}
            value={
              canAnalytics || canPosts
                ? publishedValue == null
                  ? undefined
                  : formatCount(publishedValue)
                : undefined
            }
            loading={(canAnalytics && analyticsQuery.isLoading) || (!canAnalytics && canPosts && publishedCountQuery.isLoading)}
            error={(canAnalytics && analyticsQuery.isError) || (!canAnalytics && canPosts && publishedCountQuery.isError)}
          />
        </div>
        {canChannels && !channelsQuery.isLoading && communityStats.total === 0 ? (
          <p className="mt-3 text-sm text-muted-foreground">{t('stats.emptyCommunities')}</p>
        ) : null}
        <div
          className="mt-3 rounded-xl border border-dashed border-border bg-muted/30 px-4 py-3"
          data-testid="dashboard-audience"
        >
          <p className="text-sm font-medium text-foreground">{t('stats.audience')}</p>
          <p className="mt-1 text-sm text-muted-foreground">{t('stats.audienceEmpty')}</p>
        </div>
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <DashboardListCard
          title={t('upcoming.title')}
          testId="dashboard-upcoming"
          loading={upcomingQuery.isLoading}
          error={upcomingQuery.isError}
          empty={!canPosts || upcomingItems.length === 0}
          emptyTitle={t('upcoming.emptyTitle')}
          emptyBody={t('upcoming.emptyBody')}
          emptyAction={
            canCreate ? (
              <Button asChild size="sm">
                <Link href={`/app/${workspaceId}/posts/new`}>{t('upcoming.emptyCta')}</Link>
              </Button>
            ) : (
              <Button asChild size="sm" variant="outline">
                <Link href={`/app/${workspaceId}/calendar`}>{t('quickActions.calendar')}</Link>
              </Button>
            )
          }
          onRetry={() => void upcomingQuery.refetch()}
        >
          {upcomingItems.map((post) => (
            <PostRow key={post.id} post={post} workspaceId={workspaceId} />
          ))}
        </DashboardListCard>

        <DashboardListCard
          title={t('failed.title')}
          testId="dashboard-failed"
          loading={failedQuery.isLoading}
          error={failedQuery.isError}
          empty={!canPosts || (failedQuery.data?.items?.length ?? 0) === 0}
          emptyTitle={t('failed.emptyTitle')}
          emptyBody={t('failed.emptyBody')}
          emptyAction={
            <Button asChild size="sm" variant="outline">
              <Link href={`/app/${workspaceId}/posts`}>{t('failed.emptyCta')}</Link>
            </Button>
          }
          onRetry={() => void failedQuery.refetch()}
        >
          {(failedQuery.data?.items ?? []).map((post) => (
            <li
              key={post.id}
              className="flex flex-wrap items-center justify-between gap-2 border-b border-border/60 py-2 last:border-0"
            >
              <PostRow post={post} workspaceId={workspaceId} asFragment />
              {canRetry && post.id ? (
                <Button
                  type="button"
                  size="sm"
                  variant="secondary"
                  disabled={retryMutation.isPending}
                  onClick={() => retryMutation.mutate(post)}
                  data-testid="dashboard-retry"
                >
                  {t('failed.retry')}
                </Button>
              ) : null}
            </li>
          ))}
        </DashboardListCard>

        <DashboardListCard
          title={t('channels.title')}
          testId="dashboard-channels"
          loading={channelsQuery.isLoading}
          error={channelsQuery.isError}
          empty={!canChannels || attentionChannels.length === 0}
          emptyTitle={t('channels.emptyTitle')}
          emptyBody={t('channels.emptyBody')}
          emptyAction={
            canManageChannels ? (
              <Button asChild size="sm">
                <Link href={`/app/${workspaceId}/channels`}>{t('channels.emptyCta')}</Link>
              </Button>
            ) : null
          }
          onRetry={() => void channelsQuery.refetch()}
        >
          {attentionChannels.map((channel) => (
            <ChannelRow key={channel.id} channel={channel} workspaceId={workspaceId} />
          ))}
        </DashboardListCard>

        <DashboardListCard
          title={t('grabber.title')}
          testId="dashboard-grabber"
          loading={queueQuery.isLoading || rulesQuery.isLoading}
          error={queueQuery.isError}
          empty={
            !canAutomations ||
            !firstRuleId ||
            (queueQuery.data?.items?.length ?? 0) === 0
          }
          emptyTitle={t('grabber.emptyTitle')}
          emptyBody={t('grabber.emptyBody')}
          emptyAction={
            canAutomations ? (
              <Button asChild size="sm" variant="outline">
                <Link href={`/app/${workspaceId}/automations/grabber`}>{t('grabber.emptyCta')}</Link>
              </Button>
            ) : null
          }
          onRetry={() => void queueQuery.refetch()}
          footer={
            canAutomations ? (
              <Button asChild variant="ghost" size="sm">
                <Link href={`/app/${workspaceId}/automations/grabber`}>{t('grabber.open')}</Link>
              </Button>
            ) : null
          }
        >
          {(queueQuery.data?.items ?? []).map((item) => (
            <li key={item.id} className="border-b border-border/60 py-2 text-sm last:border-0">
              <p className="font-medium text-foreground">
                {item.contentText?.slice(0, 80) || item.sourceName || item.sourcePermalink || item.id}
              </p>
              <p className="text-xs text-muted-foreground">{t('grabber.pending')}</p>
            </li>
          ))}
        </DashboardListCard>

        <DashboardListCard
          title={t('stories.title')}
          testId="dashboard-stories"
          loading={storiesQuery.isLoading}
          error={storiesQuery.isError}
          empty={!canPosts || (storiesQuery.data?.items?.length ?? 0) === 0}
          emptyTitle={t('stories.emptyTitle')}
          emptyBody={t('stories.emptyBody')}
          emptyAction={
            canCreate ? (
              <Button asChild size="sm">
                <Link href={`/app/${workspaceId}/stories/new`}>{t('stories.emptyCta')}</Link>
              </Button>
            ) : null
          }
          onRetry={() => void storiesQuery.refetch()}
        >
          {(storiesQuery.data?.items ?? []).map((post) => (
            <PostRow key={post.id} post={post} workspaceId={workspaceId} />
          ))}
        </DashboardListCard>
      </div>
    </div>
  );
}

function QuickActionCard({
  href,
  icon,
  title,
  hint,
}: {
  href: string;
  icon: React.ReactNode;
  title: string;
  hint: string;
}) {
  return (
    <Link
      href={href}
      className="flex min-h-[6.5rem] flex-col justify-between rounded-xl border border-border bg-card p-4 shadow-sm transition-colors hover:border-primary/40 hover:bg-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <span className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-primary/10 text-primary">
        {icon}
      </span>
      <span>
        <span className="block text-sm font-semibold text-foreground">{title}</span>
        <span className="mt-1 block text-xs text-muted-foreground">{hint}</span>
      </span>
    </Link>
  );
}

function StatCard({
  label,
  value,
  hint,
  loading,
  error,
  icon,
  tone = 'default',
}: {
  label: string;
  value?: number | string;
  hint?: string;
  loading?: boolean;
  error?: boolean;
  icon?: React.ReactNode;
  tone?: 'default' | 'warning';
}) {
  return (
    <div
      className={`rounded-xl border bg-card p-4 shadow-sm ${
        tone === 'warning' ? 'border-warning/40' : 'border-border'
      }`}
    >
      <div className="flex items-center justify-between gap-2 text-muted-foreground">
        <p className="text-xs font-medium uppercase tracking-wide">{label}</p>
        {icon}
      </div>
      {loading ? (
        <Skeleton className="mt-3 h-8 w-16" />
      ) : error ? (
        <p className="mt-3 text-sm text-destructive">Ошибка</p>
      ) : (
        <p className="mt-2 font-display text-3xl font-semibold tabular-nums text-foreground">
          {value ?? '0'}
        </p>
      )}
      {hint ? <p className="mt-1 text-xs text-muted-foreground">{hint}</p> : null}
    </div>
  );
}

function DashboardListCard({
  title,
  testId,
  loading,
  error,
  empty,
  emptyTitle,
  emptyBody,
  emptyAction,
  onRetry,
  children,
  footer,
}: {
  title: string;
  testId: string;
  loading: boolean;
  error: boolean;
  empty: boolean;
  emptyTitle: string;
  emptyBody: string;
  emptyAction?: React.ReactNode;
  onRetry: () => void;
  children: React.ReactNode;
  footer?: React.ReactNode;
}) {
  const t = useTranslations('dashboard');
  return (
    <section
      className="rounded-xl border border-border bg-card p-4 shadow-sm"
      data-testid={testId}
      aria-label={title}
    >
      <div className="mb-3 flex items-center justify-between gap-2">
        <h2 className="text-lg font-semibold">{title}</h2>
        {footer}
      </div>
      {loading ? (
        <div className="space-y-2" data-testid={`${testId}-skeleton`}>
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : error ? (
        <EmptyState
          icon={<AlertTriangle className="h-5 w-5" aria-hidden />}
          title={t('errorTitle')}
          description={t('errorBody')}
          titleAs="h3"
          className="py-8"
          action={
            <Button type="button" size="sm" onClick={onRetry} data-testid={`${testId}-retry`}>
              {t('retry')}
            </Button>
          }
        />
      ) : empty ? (
        <EmptyState
          title={emptyTitle}
          description={emptyBody}
          titleAs="h3"
          className="py-8"
          action={emptyAction}
        />
      ) : (
        <ul className="space-y-0">{children}</ul>
      )}
    </section>
  );
}

function PostRow({
  post,
  workspaceId,
  asFragment = false,
}: {
  post: Post;
  workspaceId: string;
  asFragment?: boolean;
}) {
  const statusLabel = postStatusLabelRu(post.status);
  const content = (
    <>
      <Link
        href={`/app/${workspaceId}/posts/${post.id}`}
        className="min-w-0 flex-1 truncate text-sm font-medium text-foreground hover:underline"
      >
        {post.title || post.id}
      </Link>
      <div className="flex items-center gap-2">
        {post.status ? <PostStatusBadge status={post.status} label={statusLabel} /> : null}
        {post.scheduledAt ? (
          <time className="text-xs text-muted-foreground" dateTime={post.scheduledAt}>
            {format(new Date(post.scheduledAt), 'd MMM HH:mm', { locale: ru })}
          </time>
        ) : null}
      </div>
    </>
  );
  if (asFragment) {
    return <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">{content}</div>;
  }
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 border-b border-border/60 py-2 last:border-0">
      {content}
    </li>
  );
}

function ChannelRow({ channel, workspaceId }: { channel: Channel; workspaceId: string }) {
  const t = useTranslations('channels');
  const status = channel.status;
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 border-b border-border/60 py-2 last:border-0">
      <div className="min-w-0">
        <Link
          href={`/app/${workspaceId}/channels`}
          className="text-sm font-medium text-foreground hover:underline"
        >
          {channel.title || channel.externalId || channel.id}
        </Link>
        <p className="text-xs text-muted-foreground">{channelTypeLabel(channel.type)}</p>
      </div>
      {status === 'active' ||
      status === 'reauth_required' ||
      status === 'no_permissions' ||
      status === 'disabled' ? (
        <ChannelStatusBadge status={status} label={t(`status.${status}`)} />
      ) : null}
    </li>
  );
}
