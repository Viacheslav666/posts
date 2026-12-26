import type {
  Channel,
  ChannelCheckResponse,
  ChannelConnectCallbackRequest,
  ChannelConnectConfirmRequest,
  ChannelConnectStartResponse,
  ChannelDiagnostics,
  ChannelPermissionCheck,
  ChannelSet,
  CreateChannelSetRequest,
  ResumeVkPublicationsRequest,
  ResumeVkPublicationsResponse,
  StartStoryConnectionRequest,
  StoryConnection,
  UpdateChannelRequest,
  UpdateChannelSetRequest,
  VkAccountConnection,
  VkConnectionDiagnostics,
} from '@posts/api-client';

import {
  ACME_WORKSPACE_ID,
  DEFAULT_PROJECT_ID,
  getWorkspace,
  PERSONAL_WORKSPACE_ID,
} from './workspace-store';

export const CHANNEL_IDS = {
  vkNews: '019a0000-chan-7000-8000-000000000001',
  tgNews: '019a0000-chan-7000-8000-000000000002',
  okBrand: '019a0000-chan-7000-8000-000000000003',
  maxBrand: '019a0000-chan-7000-8000-000000000004',
  vkShop: '019a0000-chan-7000-8000-000000000005',
  tgReauth: '019a0000-chan-7000-8000-000000000006',
  vkProfile: '019a0000-chan-7000-8000-000000000009',
  vkWallBlocked: '019a0000-chan-7000-8000-000000000010',
} as const;

export const CHANNEL_SET_ID = '019a0000-cset-7000-8000-000000000001';
export const VK_ACCOUNT_ID = '019a0000-vkac-7000-8000-000000000001';

/** Plan channel quotas used by MSW (mirrors pricing Free/Start/Pro/Agency). */
export const PLAN_CHANNEL_LIMITS: Record<string, number> = {
  free: 3,
  start: 10,
  pro: 30,
  agency: 100,
};

export type ConnectNetwork = 'vk' | 'tg' | 'ok' | 'max' | 'rutube';

type PendingConnect = {
  network: ConnectNetwork;
  workspaceId: string;
  projectId?: string;
  state: string;
};

type ChannelStoreState = {
  channels: Channel[];
  sets: ChannelSet[];
  pending: PendingConnect[];
  seq: number;
  vkAccounts: Record<string, VkAccountConnection>;
};

function permissionRow(
  scope: string,
  status: NonNullable<ChannelPermissionCheck['status']>,
  statusLabel: string,
  granted: boolean,
): ChannelPermissionCheck {
  return {
    scope,
    requiredForText: scope === 'wall' || scope === 'groups',
    granted,
    status,
    statusLabel,
  };
}

function createVkAccount(workspaceId: string): VkAccountConnection | undefined {
  if (workspaceId !== PERSONAL_WORKSPACE_ID) {
    return undefined;
  }
  return {
    accountId: VK_ACCOUNT_ID,
    displayName: 'Тестовый аккаунт ВКонтакте',
    connectionState: 'PARTIAL_PERMISSIONS',
    connectionStateLabel: 'частичные права',
    lastRefreshAt: '2026-12-23T10:00:00Z',
    tokenExpiresAt: '2026-12-23T11:00:00Z',
    linkedGroupCount: 2,
    waitingPermissionsCount: 2,
    overdueWaitingCount: 1,
    scopesConfirmed: true,
    publishingPaused: false,
    canResumePublications: true,
    reauthRecommended: false,
    errorExplanation:
      'После обновления токена пропала часть прав. Текстовые публикации могут продолжаться, посты с медиа ждут восстановления доступа.',
    lastError: undefined,
    permissions: [
      permissionRow('wall', 'granted', 'выдано', true),
      permissionRow('groups', 'granted', 'выдано', true),
      permissionRow('photos', 'lost_after_refresh', 'потеряно после обновления', false),
      permissionRow('video', 'unconfirmed', 'не подтверждено', true),
      permissionRow('docs', 'not_requested', 'не запрашивалось', false),
    ],
  };
}

function createInitialState(): ChannelStoreState {
  const now = new Date().toISOString();
  const vkAccount = createVkAccount(PERSONAL_WORKSPACE_ID);
  return {
    seq: 10,
    pending: [],
    vkAccounts: vkAccount ? { [PERSONAL_WORKSPACE_ID]: vkAccount } : {},
    sets: [
      {
        id: CHANNEL_SET_ID,
        workspaceId: PERSONAL_WORKSPACE_ID,
        name: 'Утренние посты',
        channelIds: [CHANNEL_IDS.vkNews, CHANNEL_IDS.tgNews],
      },
    ],
    channels: [
      {
        id: CHANNEL_IDS.vkNews,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'vk',
        type: 'group',
        title: 'Posts — новости',
        username: 'posts_news',
        externalId: '-501',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
        storyConnectionStatus: 'ready',
        storyConnectedAt: now,
        // BE-34 / FE-22: user token with wall scope for publishSuggested
        // OpenAPI types capabilities as Record maps; runtime uses boolean flags.
        capabilities: { publishSuggested: true } as unknown as Channel['capabilities'],
      },
      {
        id: CHANNEL_IDS.tgNews,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'tg',
        type: 'channel',
        title: '@posts_news',
        username: '@posts_news',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
      },
      {
        id: CHANNEL_IDS.okBrand,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'ok',
        type: 'group',
        title: 'Posts OK',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
      },
      {
        id: CHANNEL_IDS.maxBrand,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'max',
        type: 'chat',
        title: 'Posts Max',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
      },
      {
        id: CHANNEL_IDS.vkShop,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'vk',
        type: 'group',
        title: 'VK Витрина',
        externalId: '-502',
        status: 'no_permissions',
        statusReason: 'Missing admin rights on the community',
        timezone: 'Europe/Moscow',
        createdAt: now,
        storyConnectionStatus: 'missing',
      },
      {
        id: CHANNEL_IDS.vkWallBlocked,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'vk',
        type: 'profile',
        externalId: '123456',
        title: 'Никита Галкин',
        status: 'no_permissions',
        statusReason:
          'Публикация на личную страницу ВКонтакте недоступна при подключении через VK ID. Личную страницу можно отключить. Сообщества это не затрагивает.',
        timezone: 'Europe/Moscow',
        createdAt: now,
        storyConnectionStatus: 'missing',
      },
      {
        id: CHANNEL_IDS.tgReauth,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'tg',
        type: 'channel',
        title: '@posts_alerts',
        username: '@posts_alerts',
        status: 'reauth_required',
        statusReason: 'Bot was removed from the channel',
        timezone: 'Europe/Moscow',
        createdAt: now,
      },
      {
        id: '019a0000-chan-7000-8000-000000000007',
        workspaceId: ACME_WORKSPACE_ID,
        network: 'vk',
        type: 'group',
        title: 'Acme VK',
        externalId: '-701',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
        storyConnectionStatus: 'missing',
      },
      {
        id: '019a0000-chan-7000-8000-000000000008',
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'vk',
        type: 'group',
        title: 'VK без stories',
        username: 'posts_no_stories',
        externalId: '-503',
        status: 'active',
        timezone: 'Europe/Moscow',
        createdAt: now,
        storyConnectionStatus: 'missing',
      },
      {
        id: CHANNEL_IDS.vkProfile,
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
        network: 'vk',
        type: 'profile',
        title: 'Моя страница VK',
        username: 'id123456',
        status: 'reauth_required',
        statusReason: 'User token expired',
        timezone: 'Europe/Moscow',
        createdAt: now,
      },
    ],
  };
}

let state = createInitialState();
/** Optional per-workspace limit override (tests / demos). */
const limitOverrides = new Map<string, number>();

function nextId(prefix: string): string {
  state.seq += 1;
  return `019a0000-${prefix}-7000-8000-${String(state.seq).padStart(12, '0')}`;
}

export function resetChannelStore(): void {
  state = createInitialState();
  limitOverrides.clear();
}

export function setChannelLimitOverride(workspaceId: string, limit: number | null): void {
  if (limit === null) {
    limitOverrides.delete(workspaceId);
    return;
  }
  limitOverrides.set(workspaceId, limit);
}

export function channelLimitForWorkspace(workspaceId: string): number {
  const override = limitOverrides.get(workspaceId);
  if (typeof override === 'number') {
    return override;
  }
  const workspace = getWorkspace(workspaceId);
  const plan = workspace?.planCode ?? 'free';
  return PLAN_CHANNEL_LIMITS[plan] ?? PLAN_CHANNEL_LIMITS.free;
}

export function countActiveChannels(workspaceId: string): number {
  return state.channels.filter(
    (channel) => channel.workspaceId === workspaceId && channel.status !== 'disabled',
  ).length;
}

export function listChannels(
  workspaceId: string,
  filters?: {
    projectId?: string;
    network?: string;
    status?: string;
  },
): Channel[] {
  return state.channels.filter((channel) => {
    if (channel.workspaceId !== workspaceId) return false;
    if (filters?.projectId && channel.projectId !== filters.projectId) return false;
    if (filters?.network && channel.network !== filters.network) return false;
    if (filters?.status && channel.status !== filters.status) return false;
    return true;
  });
}

export function getChannel(channelId: string): Channel | undefined {
  return state.channels.find((channel) => channel.id === channelId);
}

export function startConnect(
  network: ConnectNetwork,
  workspaceId: string,
  projectId?: string,
): ChannelConnectStartResponse {
  const stateToken = `msw-${network}-${Date.now()}`;
  state.pending.push({ network, workspaceId, projectId, state: stateToken });

  if (network === 'tg' || network === 'max') {
    return {
      state: stateToken,
      botInviteUrl: `/app/${workspaceId}/channels?bot=${network}&state=${stateToken}`,
    };
  }

  // Local callback URL — no external OAuth host (required for offline next build / MSW).
  return {
    state: stateToken,
    authorizationUrl: `/app/${workspaceId}/channels/connect/${network}/callback?code=demo-oauth-code&state=${encodeURIComponent(stateToken)}${projectId ? `&projectId=${projectId}` : ''}`,
  };
}

function ensureWithinPlan(workspaceId: string): { error: 'plan_limit_exceeded' } | null {
  if (countActiveChannels(workspaceId) >= channelLimitForWorkspace(workspaceId)) {
    return { error: 'plan_limit_exceeded' };
  }
  return null;
}

function createChannelFromConnect(input: {
  network: ConnectNetwork;
  workspaceId: string;
  projectId?: string;
  title: string;
  username?: string;
  type: Channel['type'];
}): Channel | { error: 'plan_limit_exceeded' } {
  const limit = ensureWithinPlan(input.workspaceId);
  if (limit) return limit;

  const channel: Channel = {
    id: nextId('chan'),
    workspaceId: input.workspaceId,
    projectId: input.projectId,
    network: input.network,
    type: input.type,
    title: input.title,
    username: input.username,
    status: 'active',
    timezone: 'Europe/Moscow',
    createdAt: new Date().toISOString(),
  };
  state.channels = [...state.channels, channel];
  return channel;
}

export function connectCallback(
  network: ConnectNetwork,
  body: ChannelConnectCallbackRequest,
): Channel[] | { error: 'plan_limit_exceeded' | 'validation_failed' | 'insufficient_permissions' } {
  if (!body.workspaceId) {
    return { error: 'validation_failed' };
  }

  if (network === 'vk' || network === 'ok') {
    if (!body.code || !body.state) {
      return { error: 'validation_failed' };
    }
    const pending = state.pending.find(
      (item) => item.state === body.state && item.network === network,
    );
    if (!pending) {
      return { error: 'validation_failed' };
    }
    state.pending = state.pending.filter((item) => item.state !== body.state);
    const created = createChannelFromConnect({
      network,
      workspaceId: body.workspaceId,
      projectId: body.projectId ?? pending.projectId,
      title: network === 'vk' ? 'VK — новое сообщество' : 'OK — новая группа',
      type: 'group',
    });
    if ('error' in created) return created;
    return [created];
  }

  // Bot flows may also finish via callback with username.
  return confirmBotConnect(network, {
    workspaceId: body.workspaceId,
    projectId: body.projectId,
    username: body.username,
    chatId: body.chatId,
    forwardedMessage: body.forwardedMessage,
  });
}

export function confirmBotConnect(
  network: ConnectNetwork,
  body: ChannelConnectConfirmRequest,
): Channel[] | { error: 'plan_limit_exceeded' | 'validation_failed' | 'insufficient_permissions' } {
  if (network !== 'tg' && network !== 'max') {
    return { error: 'validation_failed' };
  }
  if (!body.workspaceId) {
    return { error: 'validation_failed' };
  }

  const username = body.username?.trim();
  if (!username && !body.chatId && !body.forwardedMessage) {
    return { error: 'validation_failed' };
  }

  if (username === '@denied' || username === 'denied') {
    return { error: 'insufficient_permissions' };
  }

  const normalized = username
    ? username.startsWith('@')
      ? username
      : `@${username}`
    : `@chat_${body.chatId ?? 'new'}`;

  const created = createChannelFromConnect({
    network,
    workspaceId: body.workspaceId,
    projectId: body.projectId,
    title: normalized,
    username: normalized,
    type: network === 'tg' ? 'channel' : 'chat',
  });
  if ('error' in created) return created;
  return [created];
}

export function updateChannel(
  channelId: string,
  body: UpdateChannelRequest,
): Channel | undefined {
  const index = state.channels.findIndex((channel) => channel.id === channelId);
  if (index < 0) return undefined;
  const current = state.channels[index]!;
  const next: Channel = {
    ...current,
    projectId: body.projectId ?? current.projectId,
    timezone: body.timezone ?? current.timezone,
  };
  state.channels = state.channels.map((channel, i) => (i === index ? next : channel));
  return next;
}

export function deleteChannel(channelId: string): boolean {
  const before = state.channels.length;
  state.channels = state.channels.filter((channel) => channel.id !== channelId);
  state.sets = state.sets.map((set) => ({
    ...set,
    channelIds: (set.channelIds ?? []).filter((id) => id !== channelId),
  }));
  return state.channels.length < before;
}

export function checkChannel(channelId: string): ChannelCheckResponse | undefined {
  const channel = getChannel(channelId);
  if (!channel) return undefined;

  // Re-check restores reauth_required → active for MSW demos.
  let status = channel.status ?? 'active';
  let statusReason = channel.statusReason;
  if (status === 'reauth_required') {
    status = 'active';
    statusReason = undefined;
    state.channels = state.channels.map((item) =>
      item.id === channelId ? { ...item, status, statusReason } : item,
    );
  }

  return {
    channelId,
    status,
    statusReason,
    checkedAt: new Date().toISOString(),
  };
}

export function listChannelSets(workspaceId: string): ChannelSet[] {
  return state.sets.filter((set) => set.workspaceId === workspaceId);
}

export function getChannelSet(setId: string): ChannelSet | undefined {
  return state.sets.find((set) => set.id === setId);
}

export function createChannelSet(
  workspaceId: string,
  body: CreateChannelSetRequest,
): ChannelSet | { error: 'validation_failed' } {
  if (!body.name?.trim()) {
    return { error: 'validation_failed' };
  }
  if ((body.channelIds?.length ?? 0) > 50) {
    return { error: 'validation_failed' };
  }
  const set: ChannelSet = {
    id: nextId('cset'),
    workspaceId,
    name: body.name.trim(),
    channelIds: body.channelIds ?? [],
  };
  state.sets = [...state.sets, set];
  return set;
}

export function updateChannelSet(
  setId: string,
  body: UpdateChannelSetRequest,
): ChannelSet | { error: 'validation_failed' } | undefined {
  const index = state.sets.findIndex((set) => set.id === setId);
  if (index < 0) return undefined;
  if (body.channelIds && body.channelIds.length > 50) {
    return { error: 'validation_failed' };
  }
  const current = state.sets[index]!;
  const next: ChannelSet = {
    ...current,
    name: body.name?.trim() || current.name,
    channelIds: body.channelIds ?? current.channelIds,
  };
  state.sets = state.sets.map((set, i) => (i === index ? next : set));
  return next;
}

export function deleteChannelSet(setId: string): boolean {
  const before = state.sets.length;
  state.sets = state.sets.filter((set) => set.id !== setId);
  return state.sets.length < before;
}

export function getStoryConnection(channelId: string): StoryConnection | undefined {
  const channel = getChannel(channelId);
  if (!channel?.network) return undefined;
  if (channel.network === 'ok') {
    return {
      channelId,
      network: 'ok',
      status: 'ready',
      connectedAt: channel.createdAt,
    };
  }
  return {
    channelId,
    network: channel.network,
    status: channel.storyConnectionStatus ?? 'missing',
    connectedAt: channel.storyConnectedAt,
    error: channel.storyConnectionError,
  };
}

export function startStoryConnection(
  channelId: string,
  body: StartStoryConnectionRequest = {},
): StoryConnection | { error: 'not_found' | 'unsupported' } {
  const channel = getChannel(channelId);
  if (!channel?.network) return { error: 'not_found' };
  if (channel.network === 'ok') {
    return {
      channelId,
      network: 'ok',
      status: 'ready',
      connectedAt: channel.createdAt,
    };
  }
  if (channel.network !== 'vk') {
    return { error: 'unsupported' };
  }

  const now = new Date().toISOString();
  const ready = body.confirmReady !== false;
  const status = ready ? 'ready' : 'pending';
  state.channels = state.channels.map((item) =>
    item.id === channelId
      ? {
          ...item,
          storyConnectionStatus: status,
          storyConnectedAt: ready ? now : item.storyConnectedAt,
          storyConnectionError: undefined,
        }
      : item,
  );

  return {
    channelId,
    network: 'vk',
    status,
    connectedAt: ready ? now : undefined,
    authorizationUrl: ready
      ? undefined
      : `/app/${channel.workspaceId}/channels?storyConnect=${channelId}`,
  };
}

export function getVkConnection(workspaceId: string): VkConnectionDiagnostics {
  const account = state.vkAccounts[workspaceId];
  return {
    workspaceId,
    accounts: account ? [account] : [],
  };
}

export function checkVkConnection(workspaceId: string): VkConnectionDiagnostics {
  return getVkConnection(workspaceId);
}

export function resumeVkPublications(
  workspaceId: string,
  body: ResumeVkPublicationsRequest = {},
): ResumeVkPublicationsResponse | { error: 'conflict'; detail: string } {
  const account = state.vkAccounts[workspaceId];
  if (!account) {
    return {
      resumedCount: 0,
      overdueCount: 0,
      confirmationRequired: false,
      message: 'Нет публикаций, которые ждут восстановления прав.',
      diagnostics: getVkConnection(workspaceId),
    };
  }
  if (body.accountId && body.accountId !== account.accountId) {
    return { error: 'conflict', detail: 'Аккаунт ВКонтакте не найден.' };
  }
  const waiting = account.waitingPermissionsCount ?? 0;
  const overdue = account.overdueWaitingCount ?? 0;
  if (waiting === 0) {
    return {
      resumedCount: 0,
      overdueCount: 0,
      confirmationRequired: false,
      message: 'Нет публикаций, которые ждут восстановления прав.',
      diagnostics: getVkConnection(workspaceId),
    };
  }
  if (!account.canResumePublications) {
    return {
      error: 'conflict',
      detail: 'Сначала восстановите разрешения ВКонтакте, затем возобновите публикации.',
    };
  }
  if (overdue > 0 && !body.confirmOverdue) {
    return {
      error: 'conflict',
      detail:
        'Часть публикаций уже просрочена. Подтвердите возобновление: они выйдут сразу после постановки в очередь.',
    };
  }
  const next: VkAccountConnection = {
    ...account,
    waitingPermissionsCount: 0,
    overdueWaitingCount: 0,
    canResumePublications: false,
  };
  state.vkAccounts[workspaceId] = next;
  return {
    resumedCount: waiting,
    overdueCount: overdue,
    confirmationRequired: false,
    message:
      overdue > 0
        ? 'Публикации возобновлены. Просроченные задачи поставлены в очередь без повторного создания.'
        : 'Публикации возобновлены без повторного создания.',
    diagnostics: getVkConnection(workspaceId),
  };
}

export function getChannelDiagnostics(channelId: string): ChannelDiagnostics | undefined {
  const channel = getChannel(channelId);
  if (!channel || channel.network !== 'vk') {
    return undefined;
  }
  const account = channel.workspaceId ? state.vkAccounts[channel.workspaceId] : undefined;
  return {
    connectionStatus: channel.status ?? 'active',
    connectionState: account?.connectionState,
    connectionStateLabel: account?.connectionStateLabel,
    lastRefreshAt: account?.lastRefreshAt,
    tokenExpiresAt: account?.tokenExpiresAt,
    linkedGroupCount: account?.linkedGroupCount,
    waitingPermissionsCount: account?.waitingPermissionsCount,
    overdueWaitingCount: account?.overdueWaitingCount,
    canResumePublications: account?.canResumePublications,
    errorExplanation: account?.errorExplanation,
    permissions: account?.permissions ?? [],
    publishingAvailability: 'Публикация не подтверждена. Проверка не создаёт пост.',
    lastError: account?.lastError,
    verifiedSummary: 'Это данные из базы. ВКонтакте сейчас не вызывался.',
    reauthRecommended: account?.reauthRecommended ?? false,
    photoProbeRan: false,
  };
}
