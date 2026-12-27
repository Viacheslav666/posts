import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import {
  chunkGroupIds,
  clearCommunityMessagesOauthBatch,
  markCommunityMessagesOauthBatchReturned,
  MAX_GROUPS_PER_OAUTH_BATCH,
  pendingBatchGroupIds,
  readCommunityMessagesOauthBatch,
  saveCommunityMessagesOauthBatch,
  uniquePositiveGroupIds,
} from './oauth-batch';

describe('community messages oauth batch', () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  afterEach(() => {
    window.sessionStorage.clear();
  });

  it('caps each oauth chunk at 15 groups', () => {
    const ids = Array.from({ length: 32 }, (_, index) => index + 1);
    const chunks = chunkGroupIds(ids);
    expect(MAX_GROUPS_PER_OAUTH_BATCH).toBe(15);
    expect(chunks).toHaveLength(3);
    expect(chunks[0]).toHaveLength(15);
    expect(chunks[1]).toHaveLength(15);
    expect(chunks[2]).toEqual([31, 32]);
    expect(chunks.every((chunk) => chunk.length <= 15)).toBe(true);
  });

  it('drops invalid and duplicate group ids', () => {
    expect(uniquePositiveGroupIds([501, 0, 501, -3, 503, Number.NaN])).toEqual([501, 503]);
  });

  it('keeps unconnected groups in the remaining queue', () => {
    saveCommunityMessagesOauthBatch({
      workspaceId: 'ws-1',
      targetGroupIds: [501, 502, 503],
      inFlight: true,
      awaitingContinue: false,
    });
    const batch = readCommunityMessagesOauthBatch();
    expect(batch).not.toBeNull();
    expect(pendingBatchGroupIds(batch!, [501])).toEqual([502, 503]);
  });

  it('marks a returned oauth step as waiting for the next batch', () => {
    saveCommunityMessagesOauthBatch({
      workspaceId: 'ws-1',
      targetGroupIds: [501, 502],
      inFlight: true,
      awaitingContinue: false,
    });
    markCommunityMessagesOauthBatchReturned();
    expect(readCommunityMessagesOauthBatch()).toMatchObject({
      inFlight: false,
      awaitingContinue: true,
      targetGroupIds: [501, 502],
    });
    clearCommunityMessagesOauthBatch();
    expect(readCommunityMessagesOauthBatch()).toBeNull();
  });

  it('stores group ids separately from progress flags', () => {
    saveCommunityMessagesOauthBatch({
      workspaceId: 'ws-1',
      targetGroupIds: [501, 503],
      inFlight: true,
      awaitingContinue: false,
    });
    expect(window.sessionStorage.getItem('posts.community-messages.oauth-batch')).toBe('501,503');
    markCommunityMessagesOauthBatchReturned();
    expect(window.sessionStorage.getItem('posts.community-messages.oauth-batch')).toBe('501,503');
    expect(readCommunityMessagesOauthBatch()).toMatchObject({
      targetGroupIds: [501, 503],
      inFlight: false,
      awaitingContinue: true,
    });
  });
});
