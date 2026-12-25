import { apiFetch } from '@/shared/api-client';
import { toApiProblemError } from '@/shared/lib/errors';

export type ContestStats = {
  participants: number;
  attempts: number;
  prizesLeft: number;
};

export type ContestWinner = {
  vkUserId: string;
  prizeWon: string;
  wonAt: string;
};

export type Contest = {
  id: string;
  workspaceId: string;
  channelId: string;
  contestType: string;
  themePreset?: string | null;
  title: string;
  postId?: string | null;
  enabled: boolean;
  config: Record<string, unknown>;
  prizes: Array<Record<string, unknown>>;
  maxAttemptsPerUser: number;
  requireSubscription: boolean;
  requireRepost: boolean;
  startsAt?: string | null;
  endsAt?: string | null;
  createdAt: string;
  updatedAt: string;
  stats: ContestStats;
  winners: ContestWinner[];
};

export type ContestCreate = {
  workspaceId: string;
  channelId: string;
  contestType: string;
  themePreset?: string;
  title: string;
  postId?: string;
  enabled?: boolean;
  maxAttemptsPerUser?: number;
  requireSubscription?: boolean;
  requireRepost?: boolean;
};

export type ContestPatch = {
  title?: string;
  postId?: string;
  enabled?: boolean;
  maxAttemptsPerUser?: number;
  requireSubscription?: boolean;
  requireRepost?: boolean;
};

export type ContestAttempt = {
  id: string;
  contestId: string;
  vkUserId: string;
  commentId?: string | null;
  moveText?: string | null;
  resultStatus: string;
  prizeWon?: string | null;
  replyText?: string | null;
  createdAt: string;
};

export type PickWinnerRequest = {
  workspaceId: string;
  channelId?: string;
  postUrl: string;
  requireLike?: boolean;
  requireRepost?: boolean;
  requireComment?: boolean;
  requireMember?: boolean;
  winnerCount?: number;
};

export type PickWinnerResponse = {
  postUrl: string;
  ownerId: number;
  postId: number;
  winners: number[];
  eligibleCount: number;
  protocol: {
    seed: string;
    seedMaterial: string;
    eligible: number[];
    filters: Record<string, unknown>;
    pickedAt: string;
  };
};

async function readJson<T>(response: Response): Promise<T> {
  const body = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw toApiProblemError(body, response.status);
  }
  return body as T;
}

export async function listContests(workspaceId: string): Promise<{ items: Contest[] }> {
  return readJson(await apiFetch(`/api/v1/contests?workspaceId=${encodeURIComponent(workspaceId)}`));
}

export async function createContest(body: ContestCreate): Promise<Contest> {
  return readJson(
    await apiFetch('/api/v1/contests', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function patchContest(id: string, body: ContestPatch): Promise<Contest> {
  return readJson(
    await apiFetch(`/api/v1/contests/${id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function deleteContest(id: string): Promise<void> {
  const response = await apiFetch(`/api/v1/contests/${id}`, { method: 'DELETE' });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw toApiProblemError(body, response.status);
  }
}

export async function listContestAttempts(id: string): Promise<{ items: ContestAttempt[] }> {
  return readJson(await apiFetch(`/api/v1/contests/${id}/attempts`));
}

export async function pickContestWinner(body: PickWinnerRequest): Promise<PickWinnerResponse> {
  return readJson(
    await apiFetch('/api/v1/contests/pick-winner', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}
