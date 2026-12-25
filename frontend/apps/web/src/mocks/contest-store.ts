import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type WorkspaceRole } from '@/shared/lib/permissions';
import { INSUFFICIENT_PERMISSIONS_CODE } from '@/shared/lib/errors';

import type { Contest, ContestAttempt, ContestCreate, PickWinnerRequest } from '@/features/contests/api/contests-api';

import { CHANNEL_IDS } from './channel-store';
import { PERSONAL_WORKSPACE_ID } from './workspace-store';

export const CONTEST_IDS = {
  roulette: '019a0000-c0a7-7000-8000-000000000001',
} as const;

type Store = {
  contests: Contest[];
  attempts: ContestAttempt[];
};

function seed(): Store {
  const now = '2026-12-20T10:00:00Z';
  return {
    contests: [
      {
        id: CONTEST_IDS.roulette,
        workspaceId: PERSONAL_WORKSPACE_ID,
        channelId: CHANNEL_IDS.vkNews,
        contestType: 'roulette',
        themePreset: 'winter_roulette',
        title: 'Зимняя рулетка',
        postId: '101',
        enabled: true,
        config: { winChance: 0.25 },
        prizes: [{ title: 'Сезонный приз', count: 3, remaining: 2 }],
        maxAttemptsPerUser: 2,
        requireSubscription: true,
        requireRepost: false,
        createdAt: now,
        updatedAt: now,
        stats: { participants: 4, attempts: 6, prizesLeft: 2 },
        winners: [{ vkUserId: '1001', prizeWon: 'Сезонный приз', wonAt: now }],
      },
    ],
    attempts: [
      {
        id: '019a0000-c0a7-7000-8000-000000000101',
        contestId: CONTEST_IDS.roulette,
        vkUserId: '1001',
        commentId: '501',
        moveText: 'крутить',
        resultStatus: 'win',
        prizeWon: 'Сезонный приз',
        replyText: 'Рулетка остановилась на призе.',
        createdAt: now,
      },
    ],
  };
}

let store = seed();

export function resetContestStore(): void {
  store = seed();
}

function problem(status: number, code: string, detail: string, title: string) {
  return HttpResponse.json({ type: 'about:blank', title, status, detail, code }, { status });
}

function roleFromAccessToken(request: Request): WorkspaceRole {
  const auth = request.headers.get('Authorization') ?? '';
  const token = auth.replace(/^Bearer\s+/i, '');
  if (token.includes('viewer')) return 'viewer';
  if (token.includes('author')) return 'author';
  if (token.includes('editor')) return 'editor';
  if (token.includes('admin')) return 'admin';
  return 'owner';
}

function requirePermission(request: Request, action: 'automations.view' | 'automations.manage') {
  const auth = request.headers.get('Authorization');
  if (!auth?.startsWith('Bearer ')) {
    return problem(401, 'unauthorized', 'Missing or invalid access token', 'Unauthorized');
  }
  if (!can(roleFromAccessToken(request), action)) {
    return problem(403, INSUFFICIENT_PERMISSIONS_CODE, 'Insufficient permissions', 'Forbidden');
  }
  return null;
}

function withStats(contest: Contest): Contest {
  const attempts = store.attempts.filter((item) => item.contestId === contest.id);
  const winners = attempts
    .filter((item) => item.prizeWon)
    .map((item) => ({
      vkUserId: item.vkUserId,
      prizeWon: item.prizeWon ?? '',
      wonAt: item.createdAt,
    }));
  const remaining = contest.prizes.reduce((sum, prize) => sum + Number(prize.remaining ?? 0), 0);
  return {
    ...contest,
    stats: {
      participants: new Set(attempts.map((item) => item.vkUserId)).size,
      attempts: attempts.length,
      prizesLeft: remaining,
    },
    winners,
  };
}

export const contestHandlers: HttpHandler[] = [
  http.get('/api/v1/contests/catalog', ({ request }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    return HttpResponse.json({
      subtitle: 'Увеличиваем продажи в группах ВКонтакте с помощью конкурсов.',
      current: [],
      mechanics: [],
      themes: [],
    });
  }),

  http.get('/api/v1/contests', ({ request }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    const url = new URL(request.url);
    const workspaceId = url.searchParams.get('workspaceId');
    const items = store.contests.filter((item) => item.workspaceId === workspaceId).map(withStats);
    return HttpResponse.json({ items });
  }),

  http.post('/api/v1/contests', async ({ request }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const body = (await request.json()) as ContestCreate;
    const now = new Date().toISOString();
    const contest: Contest = {
      id: `019a0000-c0a7-7000-8000-${String(store.contests.length + 2).padStart(12, '0')}`,
      workspaceId: body.workspaceId,
      channelId: body.channelId,
      contestType: body.contestType,
      themePreset: body.themePreset ?? null,
      title: body.title,
      postId: body.postId ?? null,
      enabled: body.enabled ?? true,
      config: {},
      prizes: [{ title: 'Приз конкурса', count: 3, remaining: 3 }],
      maxAttemptsPerUser: body.maxAttemptsPerUser ?? 1,
      requireSubscription: body.requireSubscription ?? false,
      requireRepost: body.requireRepost ?? false,
      createdAt: now,
      updatedAt: now,
      stats: { participants: 0, attempts: 0, prizesLeft: 3 },
      winners: [],
    };
    store.contests.unshift(contest);
    return HttpResponse.json(contest, { status: 201 });
  }),

  http.patch('/api/v1/contests/:id', async ({ request, params }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const contest = store.contests.find((item) => item.id === params.id);
    if (!contest) {
      return problem(404, 'not_found', 'Contest not found', 'Not Found');
    }
    const body = (await request.json()) as Partial<Contest>;
    Object.assign(contest, body, { updatedAt: new Date().toISOString() });
    return HttpResponse.json(withStats(contest));
  }),

  http.delete('/api/v1/contests/:id', ({ request, params }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    store.contests = store.contests.filter((item) => item.id !== params.id);
    store.attempts = store.attempts.filter((item) => item.contestId !== params.id);
    return new HttpResponse(null, { status: 204 });
  }),

  http.get('/api/v1/contests/:id/attempts', ({ request, params }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    return HttpResponse.json({
      items: store.attempts.filter((item) => item.contestId === params.id),
    });
  }),

  http.post('/api/v1/contests/pick-winner', async ({ request }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const body = (await request.json()) as PickWinnerRequest;
    return HttpResponse.json({
      postUrl: body.postUrl,
      ownerId: -1,
      postId: 2,
      winners: [1001, 1002].slice(0, body.winnerCount ?? 1),
      eligibleCount: 8,
      protocol: {
        seed: 'abc',
        seedMaterial: body.postUrl,
        eligible: [1001, 1002, 1003],
        filters: {
          requireLike: body.requireLike ?? true,
          requireRepost: body.requireRepost ?? false,
          requireComment: body.requireComment ?? false,
          requireMember: body.requireMember ?? true,
        },
        pickedAt: new Date().toISOString(),
      },
    });
  }),
];
