import type {
  WallAuditChannelIdsRequest,
  WallAuditConfirmRequest,
  WallAuditFinding,
  WallAuditFindingIdsRequest,
  WallAuditGroup,
  WallAuditJob,
  WallAuditStartRequest,
} from '@posts/api-client';
import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type PermissionAction } from '@/shared/lib/permissions';

import { listChannels } from './channel-store';
import { isKnownWorkspace, isMemberOfWorkspace } from './workspace-store';

let job: WallAuditJob | null = null;
let findings: WallAuditFinding[] = [];
let excludedChannelIds: string[] = [];
let progress: Record<string, { checkedUntil?: string; wallComplete?: boolean }> = {};

function problem(status: number, code: string, detail: string, title = 'Error') {
  return HttpResponse.json({ type: 'about:blank', title, status, detail, code }, { status });
}

function requireBearer(request: Request) {
  const auth = request.headers.get('Authorization');
  if (!auth?.startsWith('Bearer ')) {
    return problem(401, 'unauthorized', 'Missing or invalid access token', 'Unauthorized');
  }
  return null;
}

function roleFromAccessToken(request: Request) {
  const token = (request.headers.get('Authorization') ?? '').replace(/^Bearer\s+/i, '');
  if (token.includes('viewer')) return 'viewer' as const;
  if (token.includes('author')) return 'author' as const;
  if (token.includes('editor')) return 'editor' as const;
  if (token.includes('admin')) return 'admin' as const;
  return 'owner' as const;
}

function requirePermission(request: Request, action: PermissionAction) {
  const unauthorized = requireBearer(request);
  if (unauthorized) return unauthorized;
  if (!can(roleFromAccessToken(request), action)) {
    return problem(403, 'insufficient_permissions', `Role cannot perform ${action}`, 'Forbidden');
  }
  return null;
}

function requireWorkspace(request: Request, workspaceId: string) {
  const unauthorized = requireBearer(request);
  if (unauthorized) return unauthorized;
  if (!isKnownWorkspace(workspaceId) || !isMemberOfWorkspace(workspaceId)) {
    return problem(404, 'not_found', 'Workspace not found', 'Not found');
  }
  return null;
}

function parseTriggerWords(raw: string | undefined): string[] {
  const words: string[] = [];
  let hasBareOt = false;
  for (const item of (raw ?? '').split(/[\n,]+/)) {
    const word = item.trim();
    if (!word) {
      continue;
    }
    if (word.toLowerCase() === 'от') {
      if (!hasBareOt) {
        words.push(word);
        hasBareOt = true;
      }
      continue;
    }
    words.push(word);
  }
  return words;
}

function findingStillRelevant(item: WallAuditFinding, words: string[], searchAds: boolean): boolean {
  const trigger = (item.triggerWord ?? '').trim().toLowerCase();
  if (trigger === 'от') {
    return Boolean(searchAds && item.ad);
  }
  if (trigger && words.some((word) => word.toLowerCase() === trigger)) {
    return true;
  }
  const text = (item.postText ?? '').toLowerCase();
  if (words.some((word) => word.toLowerCase() !== 'от' && text.includes(word.toLowerCase()))) {
    return true;
  }
  if (words.some((word) => word.toLowerCase() === 'от') && /от\s+\d/.test(text)) {
    return true;
  }
  return Boolean(searchAds && item.ad);
}

const TABLE_STATUSES = new Set(['pending', 'delete_queued', 'deleting', 'deleted', 'delete_failed']);

function visibleFindings(status?: string | null) {
  const filter = status && status !== 'all' ? status : 'all';
  return findings.filter((item) => {
    if (!TABLE_STATUSES.has(item.status ?? '')) {
      return false;
    }
    if (filter === 'pending') {
      return item.status === 'pending' || item.status === 'delete_queued' || item.status === 'deleting';
    }
    if (filter === 'deleted' || filter === 'delete_failed') {
      return item.status === filter;
    }
    return true;
  });
}

function pruneFindings(words: string[], searchAds: boolean, postedFrom?: string, postedTo?: string) {
  findings = findings.filter((item) => {
    if (item.status !== 'pending') {
      return true;
    }
    const posted = (item.postedAt ?? '').slice(0, 10);
    if (postedFrom && posted < postedFrom) {
      return false;
    }
    if (postedTo && posted > postedTo) {
      return false;
    }
    return findingStillRelevant(item, words, searchAds);
  });
}

function vkGroups(workspaceId: string) {
  return listChannels(workspaceId, { network: 'vk' }).filter((channel) => channel.type !== 'profile');
}

function communityUrl(channel: { username?: string; externalId?: string; type?: string }): string {
  if (channel.username) {
    return `https://vk.com/${channel.username.replace('@', '')}`;
  }
  const id = (channel.externalId ?? '').replace('-', '');
  return channel.type === 'page' ? `https://vk.com/public${id}` : `https://vk.com/club${id}`;
}

function robotGroups(workspaceId: string) {
  const excluded = new Set(excludedChannelIds);
  let channels = vkGroups(workspaceId).filter((channel) => channel.id && !excluded.has(channel.id));
  if (job?.scope === 'selected') {
    const selected = new Set((job.channelIds ?? []).map(String));
    channels = channels.filter((channel) => channel.id && selected.has(channel.id));
  }
  return channels;
}

function groupStatus(channelId: string, postedFrom?: string): WallAuditGroup['status'] {
  const scanning =
    (job?.status === 'queued' || job?.status === 'running') &&
    (job.runChannelIds && job.runChannelIds.length > 0
      ? job.runChannelIds[job.cursorChannelIndex ?? 0]
      : job.channelIds?.[job.cursorChannelIndex ?? 0]) === channelId;
  if (scanning) {
    return 'scanning';
  }
  const row = progress[channelId];
  if (row?.wallComplete) {
    return 'checked';
  }
  if (row?.checkedUntil && postedFrom && row.checkedUntil <= postedFrom) {
    return 'checked';
  }
  return 'unchecked';
}

function listGroups(
  workspaceId: string,
  query: { q?: string | null; status?: string | null; limit: number; offset: number },
) {
  const needle = (query.q ?? '').trim().toLowerCase();
  const filter = query.status ?? 'all';
  const postedFrom = job?.postedFrom;
  const matched: WallAuditGroup[] = [];
  const uncheckedChannelIds: string[] = [];
  for (const channel of robotGroups(workspaceId)) {
    const id = channel.id ?? '';
    const title = channel.title ?? id;
    if (needle && !`${title} ${channel.username ?? ''} ${channel.externalId ?? ''}`.toLowerCase().includes(needle)) {
      continue;
    }
    const status = groupStatus(id, postedFrom);
    if (filter === 'checked' && status !== 'checked') continue;
    if (filter === 'unchecked' && status === 'checked') continue;
    matched.push({
      channelId: id,
      title,
      url: communityUrl(channel),
      username: channel.username,
      externalId: channel.externalId,
      checkedUntil: progress[id]?.checkedUntil,
      wallComplete: Boolean(progress[id]?.wallComplete),
      status,
    });
    if (status !== 'checked') {
      uncheckedChannelIds.push(id);
    }
  }
  const inList = new Set(robotGroups(workspaceId).map((channel) => channel.id));
  const available = vkGroups(workspaceId)
    .filter((channel) => channel.id && !inList.has(channel.id))
    .map((channel) => ({
      channelId: channel.id,
      title: channel.title,
      url: communityUrl(channel),
    }));
  return {
    items: matched.slice(query.offset, query.offset + query.limit),
    total: matched.length,
    uncheckedChannelIds,
    available,
  };
}

function applyJobSettings(body: WallAuditStartRequest) {
  const words = parseTriggerWords(body.triggerWords);
  pruneFindings(words, Boolean(body.searchAds), body.postedFrom, body.postedTo);
  if (!job) {
    job = {
      id: '019a0000-job0-7000-8000-000000000099',
      status: 'succeeded',
      scope: body.scope,
      channelIds: body.channelIds ?? [],
      triggerWords: words,
      searchAds: Boolean(body.searchAds),
      dailyLimit: body.dailyLimit,
      postedFrom: body.postedFrom,
      postedTo: body.postedTo,
      excludedChannelIds,
      runChannelIds: body.scanChannelIds ?? [],
      communitiesTotal: 2,
      communitiesChecked: 0,
      communitiesRemaining: 2,
      communitiesCheckedToday: 0,
      findingsCount: findings.filter((item) => TABLE_STATUSES.has(item.status ?? '')).length,
      pendingFindings: findings.filter((item) => item.status === 'pending').length,
      cancelRequested: false,
      pauseRequested: false,
      deleteRequested: false,
      cursorChannelIndex: 0,
      checkedChannelIds: [],
      createdAt: new Date().toISOString(),
      finishedAt: new Date().toISOString(),
    };
    return;
  }
  job = {
    ...job,
    scope: body.scope,
    channelIds: body.channelIds ?? [],
    triggerWords: words,
    searchAds: Boolean(body.searchAds),
    dailyLimit: body.dailyLimit,
    postedFrom: body.postedFrom,
    postedTo: body.postedTo,
    excludedChannelIds,
    runChannelIds: body.scanChannelIds ?? job.runChannelIds ?? [],
    findingsCount: findings.filter((item) => TABLE_STATUSES.has(item.status ?? '')).length,
    pendingFindings: findings.filter((item) => item.status === 'pending').length,
  };
}

function seedFindings() {
  findings = [
    {
      id: '019a0000-find-7000-8000-000000000001',
      communityTitle: 'Posts новости',
      communityUrl: 'https://vk.com/club1',
      postUrl: 'https://vk.com/wall-1_10',
      postText: 'Быстрый займ без справок',
      triggerWord: 'займ',
      ad: false,
      postedAt: '2026-12-20T10:00:00Z',
      status: 'pending',
    },
    {
      id: '019a0000-find-7000-8000-000000000002',
      communityTitle: 'VK Витрина',
      communityUrl: 'https://vk.com/club2',
      postUrl: 'https://vk.com/wall-2_11',
      postText: 'Партнёрский материал erid: 2VtzqwTest',
      triggerWord: undefined,
      ad: true,
      erid: '2VtzqwTest',
      postedAt: '2026-11-02T10:00:00Z',
      status: 'pending',
    },
  ];
}

export function seedWallAuditFailedFinding() {
  findings = [
    ...findings,
    {
      id: '019a0000-find-7000-8000-000000000003',
      communityTitle: 'Posts новости',
      communityUrl: 'https://vk.com/club1',
      postUrl: 'https://vk.com/wall-1_12',
      postText: 'Повторный займ',
      triggerWord: 'займ',
      ad: false,
      postedAt: '2026-12-21T10:00:00Z',
      status: 'delete_failed',
      deleteErrorCode: 15,
      deleteErrorMessage: 'Недостаточно прав для удаления поста',
    },
  ];
}

const CLEAR_TABLE_STATUSES = ['pending', 'delete_failed', 'deleted', 'delete_queued'] as const;

export function seedWallAuditFindings(count: number, mixedStatuses = false) {
  findings = Array.from({ length: count }, (_, index) => ({
    id: `019a0000-find-7000-8000-${String(index + 1).padStart(12, '0')}`,
    communityTitle: `Сообщество ${index + 1}`,
    communityUrl: `https://vk.com/club${index + 1}`,
    postUrl: `https://vk.com/wall-1_${index + 1}`,
    postText: `Пост ${index + 1} займ`,
    triggerWord: 'займ',
    ad: false,
    postedAt: `2026-12-${String((index % 28) + 1).padStart(2, '0')}T10:00:00Z`,
    status: mixedStatuses ? CLEAR_TABLE_STATUSES[index % CLEAR_TABLE_STATUSES.length] : 'pending',
  }));
}

export function seedWallAuditQueuedDeletion() {
  findings = findings.map((item, index) =>
    index === 0 ? { ...item, status: 'delete_queued' } : item,
  );
  if (job) {
    job = { ...job, deleteRequested: true };
  }
}

export function seedWallAuditFindingsWithAd(count: number) {
  seedWallAuditFindings(count, true);
  findings = [
    ...findings,
    {
      id: '019a0000-find-7000-8000-000000000099',
      communityTitle: 'VK Витрина',
      communityUrl: 'https://vk.com/club2',
      postUrl: 'https://vk.com/wall-2_11',
      postText: 'Партнёрский материал erid: 2VtzqwTest',
      triggerWord: undefined,
      ad: true,
      erid: '2VtzqwTest',
      postedAt: '2026-11-02T10:00:00Z',
      status: 'pending',
    },
  ];
}

export function resetWallAuditStore() {
  job = null;
  excludedChannelIds = [];
  progress = {};
  seedFindings();
}

resetWallAuditStore();

export const wallAuditHandlers: HttpHandler[] = [
  http.get('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    return HttpResponse.json({ job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/start', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditStartRequest;
    if (job?.status?.startsWith('paused')) {
      applyJobSettings(body);
      job = {
        ...job!,
        status: 'running',
        pauseRequested: false,
        errorCode: undefined,
        errorMessage: undefined,
      };
      return HttpResponse.json(job);
    }
    applyJobSettings(body);
    job = {
      ...job!,
      workspaceId: String(params.workspaceId),
      status: 'running',
      communitiesTotal: 2,
      communitiesChecked: 1,
      communitiesRemaining: 1,
      communitiesCheckedToday: 1,
      findingsCount: findings.filter((item) => TABLE_STATUSES.has(item.status ?? '')).length,
      pendingFindings: findings.filter((item) => item.status === 'pending').length,
      cancelRequested: false,
      pauseRequested: false,
      deleteRequested: false,
      cursorChannelIndex: 1,
      checkedChannelIds: [],
      runChannelIds: body.scanChannelIds ?? [],
      createdAt: new Date().toISOString(),
      startedAt: new Date().toISOString(),
      finishedAt: undefined,
    };
    const scanningId = (job.channelIds ?? [])[1] ?? robotGroups(String(params.workspaceId))[0]?.id;
    if (scanningId) {
      progress[scanningId] = { checkedUntil: body.postedFrom };
    }
    return HttpResponse.json(job);
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/settings', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job?.status === 'queued' || job?.status === 'running') {
      return problem(409, 'conflict', 'Остановите обход, чтобы сохранить новые настройки');
    }
    const body = (await request.json()) as WallAuditStartRequest;
    applyJobSettings(body);
    return HttpResponse.json(job);
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/pause', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job) job = { ...job, status: 'paused', pauseRequested: true };
    return HttpResponse.json(job);
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/resume', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job) job = { ...job, status: 'running', pauseRequested: false };
    return HttpResponse.json(job);
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/stop', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job) job = { ...job, status: 'paused', pauseRequested: true };
    return HttpResponse.json(job);
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/reset', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job) {
      job = {
        ...job,
        status: 'running',
        pauseRequested: false,
        cancelRequested: false,
        communitiesChecked: 0,
        communitiesRemaining: job.communitiesTotal ?? 2,
        cursorChannelIndex: 0,
        checkedChannelIds: [],
        errorCode: undefined,
        errorMessage: undefined,
        finishedAt: undefined,
      };
    }
    return HttpResponse.json(job);
  }),
  http.get('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/groups', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const url = new URL(request.url);
    const limit = Math.min(Math.max(Number(url.searchParams.get('limit') ?? '25') || 25, 1), 100);
    const offset = Math.max(Number(url.searchParams.get('offset') ?? '0') || 0, 0);
    return HttpResponse.json(
      listGroups(String(params.workspaceId), {
        q: url.searchParams.get('q'),
        status: url.searchParams.get('status'),
        limit,
        offset,
      }),
    );
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/groups/exclude', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job?.status === 'queued' || job?.status === 'running') {
      return problem(409, 'conflict', 'Остановите обход, чтобы изменить список групп');
    }
    const body = (await request.json()) as WallAuditChannelIdsRequest;
    excludedChannelIds = Array.from(new Set([...excludedChannelIds, ...(body.channelIds ?? [])]));
    if (job) {
      job = { ...job, excludedChannelIds };
    }
    return HttpResponse.json(listGroups(String(params.workspaceId), { status: 'all', limit: 25, offset: 0 }));
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/groups/include', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    if (job?.status === 'queued' || job?.status === 'running') {
      return problem(409, 'conflict', 'Остановите обход, чтобы изменить список групп');
    }
    const body = (await request.json()) as WallAuditChannelIdsRequest;
    const add = new Set(body.channelIds ?? []);
    excludedChannelIds = excludedChannelIds.filter((id) => !add.has(id));
    if (job) {
      job = {
        ...job,
        excludedChannelIds,
        channelIds: job.scope === 'selected' ? Array.from(new Set([...(job.channelIds ?? []), ...add])) : job.channelIds,
      };
    }
    return HttpResponse.json(listGroups(String(params.workspaceId), { status: 'all', limit: 25, offset: 0 }));
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/groups/reset-progress', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditConfirmRequest;
    if (!body.confirm) {
      return problem(400, 'validation_failed', 'Подтвердите очистку данных о проверках');
    }
    progress = {};
    if (job) {
      job = { ...job, checkedChannelIds: [], communitiesChecked: 0, cursorChannelIndex: 0 };
    }
    return HttpResponse.json({ updated: 0, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/clear-results', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditConfirmRequest;
    if (!body.confirm) {
      return problem(400, 'validation_failed', 'Подтвердите очистку результатов проверки');
    }
    const updated = findings.length;
    findings = [];
    progress = {};
    if (job) {
      job = { ...job, findingsCount: 0, pendingFindings: 0, checkedChannelIds: [], communitiesChecked: 0 };
    }
    return HttpResponse.json({ updated, job });
  }),
  http.get('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const url = new URL(request.url);
    const month = url.searchParams.get('month') ?? 'all';
    const sort = url.searchParams.get('sort') ?? 'newest';
    const status = url.searchParams.get('status') ?? 'all';
    const limit = Math.min(Math.max(Number(url.searchParams.get('limit') ?? '25') || 25, 1), 1000);
    const offset = Math.max(Number(url.searchParams.get('offset') ?? '0') || 0, 0);
    let items = visibleFindings(status);
    if (month && month !== 'all') {
      items = items.filter((item) => (item.postedAt ?? '').startsWith(month));
    }
    items = [...items].sort((a, b) => {
      const left = a.postedAt ?? '';
      const right = b.postedAt ?? '';
      return sort === 'oldest' ? left.localeCompare(right) : right.localeCompare(left);
    });
    const total = items.length;
    const months = Array.from(
      new Set(visibleFindings('all').map((item) => (item.postedAt ?? '').slice(0, 7))),
    );
    return HttpResponse.json({ items: items.slice(offset, offset + limit), total, months });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/hide', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditFindingIdsRequest;
    const ids = new Set(body.ids ?? []);
    let updated = 0;
    findings = findings.map((item) => {
      if (
        item.id &&
        ids.has(item.id) &&
        (item.status === 'pending' || item.status === 'delete_failed' || item.status === 'deleted')
      ) {
        updated += 1;
        return { ...item, status: 'hidden' };
      }
      return item;
    });
    return HttpResponse.json({ updated, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/delete', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditFindingIdsRequest;
    if (!body.confirm) {
      return problem(400, 'validation_failed', 'Подтвердите удаление постов');
    }
    const ids = new Set(body.ids ?? []);
    let updated = 0;
    findings = findings.map((item) => {
      const match = body.allActive || (item.id ? ids.has(item.id) : false);
      if (!match || (item.status !== 'pending' && item.status !== 'delete_failed')) return item;
      if (body.skipAds && item.ad) return item;
      updated += 1;
      return { ...item, status: 'deleted', deleteErrorCode: undefined, deleteErrorMessage: undefined };
    });
    return HttpResponse.json({ updated, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/stop-deletions', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    let updated = 0;
    findings = findings.map((item) => {
      if (item.status !== 'delete_queued' && item.status !== 'deleting') return item;
      updated += 1;
      return { ...item, status: 'pending', deleteErrorCode: undefined, deleteErrorMessage: undefined };
    });
    if (job) {
      job = { ...job, deleteRequested: false };
    }
    return HttpResponse.json({ updated, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/hide-deleted', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    let updated = 0;
    findings = findings.map((item) => {
      if (item.status !== 'deleted') return item;
      updated += 1;
      return { ...item, status: 'hidden' };
    });
    return HttpResponse.json({ updated, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/clear', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    let updated = 0;
    findings = findings.map((item) => {
      if (!TABLE_STATUSES.has(item.status ?? '') || item.ad || item.erid) return item;
      updated += 1;
      return { ...item, status: 'hidden' };
    });
    return HttpResponse.json({ updated, job });
  }),
];
