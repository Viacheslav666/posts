import type {
  WallAuditFinding,
  WallAuditFindingIdsRequest,
  WallAuditJob,
  WallAuditStartRequest,
} from '@posts/api-client';
import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type PermissionAction } from '@/shared/lib/permissions';

import { isKnownWorkspace, isMemberOfWorkspace } from './workspace-store';

let job: WallAuditJob | null = null;
let findings: WallAuditFinding[] = [];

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
  return (raw ?? '')
    .split(/[\n,]+/)
    .map((item) => item.trim())
    .filter((item) => item && item.toLowerCase() !== 'от');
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
  if (words.some((word) => text.includes(word.toLowerCase()))) {
    return true;
  }
  if (/от\s+\d/.test(text)) {
    return true;
  }
  return Boolean(searchAds && item.ad);
}

function pruneFindings(words: string[], searchAds: boolean, postedFrom?: string) {
  findings = findings.filter((item) => {
    if (item.status !== 'pending') {
      return true;
    }
    if (postedFrom && (item.postedAt ?? '').slice(0, 10) < postedFrom) {
      return false;
    }
    return findingStillRelevant(item, words, searchAds);
  });
}

function applyJobSettings(body: WallAuditStartRequest) {
  const words = parseTriggerWords(body.triggerWords);
  pruneFindings(words, Boolean(body.searchAds), body.postedFrom);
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
      communitiesTotal: 2,
      communitiesChecked: 0,
      communitiesRemaining: 2,
      communitiesCheckedToday: 0,
      findingsCount: findings.filter((item) => item.status === 'pending').length,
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
    findingsCount: findings.filter((item) => item.status === 'pending').length,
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

export function seedWallAuditFindings(count: number) {
  findings = Array.from({ length: count }, (_, index) => ({
    id: `019a0000-find-7000-8000-${String(index + 1).padStart(12, '0')}`,
    communityTitle: `Сообщество ${index + 1}`,
    communityUrl: `https://vk.com/club${index + 1}`,
    postUrl: `https://vk.com/wall-1_${index + 1}`,
    postText: `Пост ${index + 1} займ`,
    triggerWord: 'займ',
    ad: false,
    postedAt: `2026-12-${String((index % 28) + 1).padStart(2, '0')}T10:00:00Z`,
    status: 'pending',
  }));
}

export function resetWallAuditStore() {
  job = null;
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
      findingsCount: findings.length,
      pendingFindings: findings.filter((item) => item.status === 'pending').length,
      cancelRequested: false,
      pauseRequested: false,
      deleteRequested: false,
      cursorChannelIndex: 1,
      checkedChannelIds: [],
      createdAt: new Date().toISOString(),
      startedAt: new Date().toISOString(),
      finishedAt: undefined,
    };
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
  http.get('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const url = new URL(request.url);
    const month = url.searchParams.get('month') ?? 'all';
    const sort = url.searchParams.get('sort') ?? 'newest';
    const limit = Math.min(Math.max(Number(url.searchParams.get('limit') ?? '25') || 25, 1), 100);
    const offset = Math.max(Number(url.searchParams.get('offset') ?? '0') || 0, 0);
    let items = findings.filter((item) => item.status === 'pending');
    if (month && month !== 'all') {
      items = items.filter((item) => (item.postedAt ?? '').startsWith(month));
    }
    items = [...items].sort((a, b) => {
      const left = a.postedAt ?? '';
      const right = b.postedAt ?? '';
      return sort === 'oldest' ? left.localeCompare(right) : right.localeCompare(left);
    });
    const total = items.length;
    const months = Array.from(new Set(findings.filter((item) => item.status === 'pending').map((item) => (item.postedAt ?? '').slice(0, 7))));
    return HttpResponse.json({ items: items.slice(offset, offset + limit), total, months });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/hide', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as WallAuditFindingIdsRequest;
    const ids = new Set(body.ids ?? []);
    let updated = 0;
    findings = findings.map((item) => {
      if (item.id && ids.has(item.id) && item.status === 'pending') {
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
      if (!match || item.status !== 'pending') return item;
      if (body.skipAds && item.ad) return item;
      updated += 1;
      return { ...item, status: 'deleted' };
    });
    return HttpResponse.json({ updated, job });
  }),
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/wall-audit/findings/clear', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    let updated = 0;
    findings = findings.map((item) => {
      if (item.status !== 'pending' || item.ad || item.erid) return item;
      updated += 1;
      return { ...item, status: 'hidden' };
    });
    return HttpResponse.json({ updated, job });
  }),
];
