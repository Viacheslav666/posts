export const MAX_GROUPS_PER_OAUTH_BATCH = 15;
export const COMMUNITY_MESSAGES_OAUTH_BATCH_KEY = 'posts.community-messages.oauth-batch';
export const COMMUNITY_MESSAGES_OAUTH_BATCH_META_KEY = 'posts.community-messages.oauth-batch-meta';
const COMMUNITY_MESSAGES_OAUTH_BATCH_IN_FLIGHT_KEY = 'posts.community-messages.oauth-batch-in-flight';
const COMMUNITY_MESSAGES_OAUTH_BATCH_AWAITING_KEY = 'posts.community-messages.oauth-batch-awaiting';

export type CommunityMessagesOauthBatch = {
  workspaceId: string;
  targetGroupIds: number[];
  inFlight: boolean;
  awaitingContinue: boolean;
};

type CommunityMessagesOauthBatchMeta = {
  workspaceId: string;
  inFlight: boolean;
  awaitingContinue: boolean;
};

export function uniquePositiveGroupIds(ids: Array<number | null | undefined>): number[] {
  const seen = new Set<number>();
  const result: number[] = [];
  for (const id of ids) {
    if (typeof id !== 'number' || !Number.isFinite(id) || id <= 0 || seen.has(id)) {
      continue;
    }
    seen.add(id);
    result.push(id);
  }
  return result;
}

export function chunkGroupIds(
  ids: number[],
  size: number = MAX_GROUPS_PER_OAUTH_BATCH,
): number[][] {
  const unique = uniquePositiveGroupIds(ids);
  const batchSize = Math.max(1, Math.min(size, MAX_GROUPS_PER_OAUTH_BATCH));
  const chunks: number[][] = [];
  for (let index = 0; index < unique.length; index += batchSize) {
    chunks.push(unique.slice(index, index + batchSize));
  }
  return chunks;
}

export function pendingBatchGroupIds(
  batch: CommunityMessagesOauthBatch,
  connectedGroupIds: Iterable<number>,
): number[] {
  const connected = new Set(connectedGroupIds);
  return uniquePositiveGroupIds(batch.targetGroupIds).filter((id) => !connected.has(id));
}

function parseStoredGroupIds(raw: string | null): number[] {
  if (!raw) {
    return [];
  }
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (Array.isArray(parsed)) {
      return uniquePositiveGroupIds(parsed.map((id) => Number(id)));
    }
  } catch {
    // Fall through to the comma-separated form.
  }
  return uniquePositiveGroupIds(raw.split(',').map((part) => Number.parseInt(part.trim(), 10)));
}

function readBatchMeta(): CommunityMessagesOauthBatchMeta | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const raw = window.sessionStorage.getItem(COMMUNITY_MESSAGES_OAUTH_BATCH_META_KEY);
  if (!raw) {
    return null;
  }
  try {
    const parsed = JSON.parse(raw) as CommunityMessagesOauthBatchMeta;
    if (!parsed.workspaceId) {
      return null;
    }
    return {
      workspaceId: parsed.workspaceId,
      inFlight: readFlag(COMMUNITY_MESSAGES_OAUTH_BATCH_IN_FLIGHT_KEY, Boolean(parsed.inFlight)),
      awaitingContinue: readFlag(
        COMMUNITY_MESSAGES_OAUTH_BATCH_AWAITING_KEY,
        Boolean(parsed.awaitingContinue),
      ),
    };
  } catch {
    return null;
  }
}

function writeBatchMeta(meta: CommunityMessagesOauthBatchMeta): void {
  window.sessionStorage.setItem(
    COMMUNITY_MESSAGES_OAUTH_BATCH_META_KEY,
    JSON.stringify({ workspaceId: meta.workspaceId }),
  );
  writeBatchProgress({
    inFlight: meta.inFlight,
    awaitingContinue: meta.awaitingContinue,
  });
}

function writeBatchProgress(progress: { inFlight: boolean; awaitingContinue: boolean }): void {
  window.sessionStorage.setItem(
    COMMUNITY_MESSAGES_OAUTH_BATCH_IN_FLIGHT_KEY,
    progress.inFlight ? '1' : '0',
  );
  window.sessionStorage.setItem(
    COMMUNITY_MESSAGES_OAUTH_BATCH_AWAITING_KEY,
    progress.awaitingContinue ? '1' : '0',
  );
}

function readFlag(key: string, fallback: boolean): boolean {
  const raw = window.sessionStorage.getItem(key);
  if (raw === '1') {
    return true;
  }
  if (raw === '0') {
    return false;
  }
  return fallback;
}

export function saveCommunityMessagesOauthBatch(batch: CommunityMessagesOauthBatch): void {
  if (typeof window === 'undefined') {
    return;
  }
  const targetGroupIds = uniquePositiveGroupIds(batch.targetGroupIds);
  window.sessionStorage.setItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY, targetGroupIds.join(','));
  writeBatchMeta({
    workspaceId: batch.workspaceId,
    inFlight: Boolean(batch.inFlight),
    awaitingContinue: Boolean(batch.awaitingContinue),
  });
}

export function updateCommunityMessagesOauthBatchProgress(progress: {
  inFlight: boolean;
  awaitingContinue: boolean;
}): void {
  if (typeof window === 'undefined') {
    return;
  }
  if (!window.sessionStorage.getItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY)) {
    return;
  }
  writeBatchProgress({
    inFlight: Boolean(progress.inFlight),
    awaitingContinue: Boolean(progress.awaitingContinue),
  });
}

export function readCommunityMessagesOauthBatch(): CommunityMessagesOauthBatch | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const rawIds = window.sessionStorage.getItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY);
  const meta = readBatchMeta();
  if (rawIds && meta) {
    const targetGroupIds = parseStoredGroupIds(rawIds);
    if (targetGroupIds.length === 0) {
      return null;
    }
    return {
      workspaceId: meta.workspaceId,
      targetGroupIds,
      inFlight: meta.inFlight,
      awaitingContinue: meta.awaitingContinue,
    };
  }
  if (!rawIds) {
    return null;
  }
  try {
    const parsed = JSON.parse(rawIds) as CommunityMessagesOauthBatch;
    if (!parsed.workspaceId || !Array.isArray(parsed.targetGroupIds)) {
      return null;
    }
    const targetGroupIds = uniquePositiveGroupIds(parsed.targetGroupIds);
    if (targetGroupIds.length === 0) {
      return null;
    }
    return {
      workspaceId: parsed.workspaceId,
      targetGroupIds,
      inFlight: Boolean(parsed.inFlight),
      awaitingContinue: Boolean(parsed.awaitingContinue),
    };
  } catch {
    return null;
  }
}

export function clearCommunityMessagesOauthBatch(): void {
  if (typeof window === 'undefined') {
    return;
  }
  window.sessionStorage.removeItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY);
  window.sessionStorage.removeItem(COMMUNITY_MESSAGES_OAUTH_BATCH_META_KEY);
  window.sessionStorage.removeItem(COMMUNITY_MESSAGES_OAUTH_BATCH_IN_FLIGHT_KEY);
  window.sessionStorage.removeItem(COMMUNITY_MESSAGES_OAUTH_BATCH_AWAITING_KEY);
}

export function markCommunityMessagesOauthBatchReturned(): void {
  updateCommunityMessagesOauthBatchProgress({
    inFlight: false,
    awaitingContinue: true,
  });
}
