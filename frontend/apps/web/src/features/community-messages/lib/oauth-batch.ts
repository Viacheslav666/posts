export const MAX_GROUPS_PER_OAUTH_BATCH = 15;
export const COMMUNITY_MESSAGES_OAUTH_BATCH_KEY = 'posts.community-messages.oauth-batch';

export type CommunityMessagesOauthBatch = {
  workspaceId: string;
  targetGroupIds: number[];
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

export function saveCommunityMessagesOauthBatch(batch: CommunityMessagesOauthBatch): void {
  if (typeof window === 'undefined') {
    return;
  }
  window.sessionStorage.setItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY, JSON.stringify(batch));
}

export function readCommunityMessagesOauthBatch(): CommunityMessagesOauthBatch | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const raw = window.sessionStorage.getItem(COMMUNITY_MESSAGES_OAUTH_BATCH_KEY);
  if (!raw) {
    return null;
  }
  try {
    const parsed = JSON.parse(raw) as CommunityMessagesOauthBatch;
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
}

export function markCommunityMessagesOauthBatchReturned(): void {
  const batch = readCommunityMessagesOauthBatch();
  if (!batch) {
    return;
  }
  saveCommunityMessagesOauthBatch({
    ...batch,
    inFlight: false,
    awaitingContinue: true,
  });
}
