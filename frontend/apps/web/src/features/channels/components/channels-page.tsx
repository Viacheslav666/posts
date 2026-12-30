'use client';

import type { Channel } from '@posts/api-client';
import {
  Button,
  EmptyState,
  NetworkIcon,
  Skeleton,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
} from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { Radio, ShieldOff } from 'lucide-react';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useEffect, useMemo, useState } from 'react';
import { useTranslations } from 'next-intl';

import { useBillingPlans } from '@/features/billing/hooks/use-billing-queries';
import { readPlanLimit } from '@/features/billing/model/limits';
import { listProjects, getWorkspace } from '@/features/workspace/api/workspace-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

import { getVkConnection, listChannels } from '../api/channels-api';
import { toSocialNetwork } from '../model/network-map';
import { CONNECTABLE_NETWORKS, type ConnectableNetwork } from '../model/types';
import { isVkPersonalPage } from '../model/vk-personal-page';
import { ChannelCard } from './channel-card';
import { ChannelSetsPanel } from './channel-sets-panel';
import { ConnectFirstChannel } from './connect-first-channel';
import { ConnectWizardDialog } from './connect-wizard-dialog';
import { PlanLimitBanner } from './plan-limit-banner';
import { VkConnectionPanel } from './vk-connection-panel';

type ChannelsPageProps = {
  workspaceId: string;
};

function groupByNetwork(channels: Channel[]): Record<string, Channel[]> {
  const groups: Record<string, Channel[]> = {
    vk: [],
    tg: [],
    ok: [],
    max: [],
    rutube: [],
  };
  for (const channel of channels) {
    const key = channel.network ?? 'vk';
    if (!groups[key]) {
      groups[key] = [];
    }
    groups[key].push(channel);
  }
  return groups;
}

export function ChannelsPage({ workspaceId }: ChannelsPageProps) {
  const t = useTranslations('channels');
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const canManageSets = useCan('channel_sets.manage', workspaceId);
  const router = useRouter();
  const pathname = usePathname() ?? `/app/${workspaceId}/channels`;
  const searchParams = useSearchParams();
  const urlTab =
    searchParams?.get('tab') === 'sets'
      ? 'sets'
      : searchParams?.get('tab') === 'connect'
        ? 'connect'
        : 'grid';
  const [tab, setTab] = useState(urlTab);
  const [wizardNetwork, setWizardNetwork] = useState<ConnectableNetwork | null>(null);
  const [showPlanLimit, setShowPlanLimit] = useState(false);
  const [search, setSearch] = useState('');
  const [shown, setShown] = useState(40);

  useEffect(() => {
    setTab(urlTab);
  }, [urlTab]);

  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId, limit: 100 }),
    enabled: canView,
  });

  const connection = useQuery({
    queryKey: queryKeys.channels.vkConnection(workspaceId),
    queryFn: () => getVkConnection(workspaceId),
    enabled: canView,
  });
  const accounts = new Map((connection.data?.accounts ?? []).map((a) => [a.accountId, a]));

  const workspaceQuery = useQuery({
    queryKey: queryKeys.workspaces.detail(workspaceId),
    queryFn: () => getWorkspace(workspaceId),
    enabled: canView,
  });

  const projectsQuery = useQuery({
    queryKey: queryKeys.projects.list(workspaceId),
    queryFn: () => listProjects(workspaceId),
    enabled: canView,
  });

  const channels = useMemo(() => {
    const all = channelsQuery.data?.items ?? [];
    const q = search.trim().toLowerCase();
    if (!q) return all;
    return all.filter((channel) => {
      const title = (channel.title ?? '').toLowerCase();
      const username = (channel.username ?? '').toLowerCase();
      return title.includes(q) || username.includes(q);
    });
  }, [channelsQuery.data?.items, search]);
  const projects = projectsQuery.data?.items ?? [];
  const grouped = useMemo(() => groupByNetwork(channels), [channels]);
  const allChannels = channelsQuery.data?.items ?? [];
  const used = allChannels.filter((channel) => channel.status !== 'disabled').length;
  const connectedCount = allChannels.filter((channel) => channel.status === 'active').length;
  const plans = useBillingPlans(canView);
  const plan = plans.data?.find((item) => item.code === workspaceQuery.data?.planCode);
  const limit = readPlanLimit(plan, 'channels');

  if (!canView) {
    return (
      <EmptyState
        icon={<ShieldOff className="h-6 w-6" aria-hidden />}
        title={t('forbiddenTitle')}
        description={t('forbiddenBody')}
      />
    );
  }

  if (channelsQuery.isLoading || workspaceQuery.isLoading || plans.isLoading) {
    return (
      <div className="space-y-4" data-testid="channels-loading">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-24 w-full" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="channels-page">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        {canManage ? (
          <Button
            type="button"
            onClick={() => setWizardNetwork('vk')}
            data-testid="channels-connect"
          >
            {t('connect.cta')}
          </Button>
        ) : null}
      </header>

      <div className="grid gap-3 sm:grid-cols-2" data-testid="channels-summary">
        <div className="rounded-lg border border-border bg-card px-4 py-3">
          <p className="text-sm text-muted-foreground">{t('summaryTotal')}</p>
          <p className="text-3xl font-semibold tracking-tight" data-testid="channels-summary-total">
            {allChannels.length}
          </p>
        </div>
        <div className="rounded-lg border border-border bg-card px-4 py-3">
          <p className="text-sm text-muted-foreground">{t('summaryConnected')}</p>
          <p
            className="text-3xl font-semibold tracking-tight"
            data-testid="channels-summary-connected"
          >
            {connectedCount}
          </p>
        </div>
      </div>

      <input
        type="search"
        value={search}
        onChange={(event) => {
          setSearch(event.target.value);
          setShown(40);
        }}
        placeholder={t('searchPlaceholder')}
        className="h-10 w-full rounded-md border border-border bg-background px-3 text-sm"
        data-testid="channels-search"
      />

      {limit !== null && (
        <PlanLimitBanner
          used={used}
          limit={limit}
          workspaceId={workspaceId}
          showUpgrade={showPlanLimit}
        />
      )}

      <VkConnectionPanel
        workspaceId={workspaceId}
        canManage={canManage}
        onReconnect={() => setWizardNetwork('vk')}
      />

      {channels.length === 0 ? (
        canManage ? (
          <ConnectFirstChannel
            workspaceId={workspaceId}
            variant="onboarding"
            onConnected={() => void channelsQuery.refetch()}
            onPlanLimit={() => setShowPlanLimit(true)}
          />
        ) : (
          <EmptyState
            icon={<Radio className="h-6 w-6" aria-hidden />}
            title={t('emptyTitle')}
            description={t('emptyBody')}
          />
        )
      ) : (
        <Tabs
          value={tab}
          onValueChange={(value) => {
            const next = value === 'sets' || value === 'connect' ? value : 'grid';
            setTab(next);
            const params = new URLSearchParams(searchParams?.toString() ?? '');
            if (next === 'grid') {
              params.delete('tab');
            } else {
              params.set('tab', next);
            }
            const query = params.toString();
            router.replace(query ? `${pathname}?${query}` : pathname, { scroll: false });
          }}
        >
          <TabsList>
            <TabsTrigger value="grid">{t('tabs.grid')}</TabsTrigger>
            <TabsTrigger value="sets">{t('tabs.sets')}</TabsTrigger>
            {canManage ? <TabsTrigger value="connect">{t('tabs.connect')}</TabsTrigger> : null}
          </TabsList>

          <TabsContent value="grid" className="space-y-8 pt-4">
            {CONNECTABLE_NETWORKS.map((network) => {
              const items = grouped[network] ?? [];
              const icon = toSocialNetwork(network);
              const personalPages =
                network === 'vk' ? items.filter((channel) => isVkPersonalPage(channel)) : [];
              const communities =
                network === 'vk' ? items.filter((channel) => !isVkPersonalPage(channel)) : items;
              return (
                <section key={network} aria-label={t(`networks.${network}`)} className="space-y-3">
                  <div className="flex items-center justify-between gap-2">
                    <h2 className="flex items-center gap-2 text-lg font-semibold">
                      {icon ? <NetworkIcon network={icon} size="sm" /> : null}
                      {t(`networks.${network}`)}
                      <span className="text-sm font-normal text-muted-foreground">
                        ({items.length})
                      </span>
                    </h2>
                    {canManage ? (
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={() => setWizardNetwork(network)}
                        data-testid={`connect-${network}`}
                      >
                        {t('connect.add')}
                      </Button>
                    ) : null}
                  </div>
                  {items.length === 0 ? (
                    <p className="text-sm text-muted-foreground">{t('grid.emptyNetwork')}</p>
                  ) : (
                    <>
                      {personalPages.length > 0 ? (
                        <div className="space-y-3" data-testid="vk-personal-pages">
                          <h3 className="text-sm font-semibold text-foreground">
                            {t('personalPages.title')}
                            <span className="ml-2 text-sm font-normal text-muted-foreground">
                              ({personalPages.length})
                            </span>
                          </h3>
                          <ul className="grid gap-3 sm:grid-cols-2">
                            {personalPages.map((channel) => (
                              <ChannelCard
                                key={channel.id}
                                channel={channel}
                                vkAccount={
                                  channel.socialAccountId
                                    ? accounts.get(channel.socialAccountId)
                                    : undefined
                                }
                                workspaceId={workspaceId}
                                projects={projects}
                                canManage={canManage}
                                onReconnect={(net) => setWizardNetwork(net)}
                              />
                            ))}
                          </ul>
                        </div>
                      ) : null}
                      {communities.length === 0 ? null : (
                        <div
                          className="space-y-3"
                          data-testid={network === 'vk' ? 'vk-communities' : undefined}
                        >
                          {network === 'vk' && personalPages.length > 0 ? (
                            <h3 className="text-sm font-semibold text-foreground">
                              {t('personalPages.communities')}
                              <span className="ml-2 text-sm font-normal text-muted-foreground">
                                ({communities.length})
                              </span>
                            </h3>
                          ) : null}
                          <ul className="grid gap-3 sm:grid-cols-2">
                            {communities.slice(0, shown).map((channel) => (
                              <ChannelCard
                                key={channel.id}
                                channel={channel}
                                vkAccount={
                                  channel.socialAccountId
                                    ? accounts.get(channel.socialAccountId)
                                    : undefined
                                }
                                workspaceId={workspaceId}
                                projects={projects}
                                canManage={canManage}
                                onReconnect={(net) => setWizardNetwork(net)}
                              />
                            ))}
                          </ul>
                          {communities.length > shown ? (
                            <Button
                              type="button"
                              variant="outline"
                              onClick={() => setShown((value) => value + 40)}
                            >
                              {t('showMore')}
                            </Button>
                          ) : null}
                        </div>
                      )}
                    </>
                  )}
                </section>
              );
            })}
          </TabsContent>

          <TabsContent value="sets" className="pt-4">
            <ChannelSetsPanel
              workspaceId={workspaceId}
              channels={channels}
              canManage={canManageSets}
            />
          </TabsContent>

          {canManage ? (
            <TabsContent value="connect" className="pt-4">
              <ConnectFirstChannel
                workspaceId={workspaceId}
                onConnected={() => void channelsQuery.refetch()}
                onPlanLimit={() => setShowPlanLimit(true)}
              />
            </TabsContent>
          ) : null}
        </Tabs>
      )}

      <ConnectWizardDialog
        network={wizardNetwork}
        workspaceId={workspaceId}
        open={wizardNetwork !== null}
        onOpenChange={(open) => {
          if (!open) setWizardNetwork(null);
        }}
        onConnected={() => void channelsQuery.refetch()}
        onPlanLimit={() => setShowPlanLimit(true)}
      />
    </div>
  );
}
