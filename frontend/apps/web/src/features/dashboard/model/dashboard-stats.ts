import type { Channel } from '@posts/api-client';

import { listPosts, type ListPostsParams } from '@/features/posts/api/posts-api';

export const POST_COUNT_CAP = 3000;

export type CommunityStats = {
  total: number;
  pages: number;
  groups: number;
  channelsAndChats: number;
  active: number;
  attention: number;
};

export type CountResult = {
  count: number;
  capped: boolean;
};

const ATTENTION_STATUSES = new Set(['reauth_required', 'no_permissions']);

export function summarizeCommunities(channels: Channel[]): CommunityStats {
  let pages = 0;
  let groups = 0;
  let channelsAndChats = 0;
  let active = 0;
  let attention = 0;

  for (const channel of channels) {
    if (channel.type === 'page' || channel.type === 'profile') {
      pages += 1;
    } else if (channel.type === 'group') {
      groups += 1;
    } else if (channel.type === 'channel' || channel.type === 'chat') {
      channelsAndChats += 1;
    }
    if (channel.status === 'active') {
      active += 1;
    }
    if (channel.status && ATTENTION_STATUSES.has(channel.status)) {
      attention += 1;
    }
  }

  return {
    total: channels.length,
    pages,
    groups,
    channelsAndChats,
    active,
    attention,
  };
}

export function formatCount(result: CountResult | number | undefined): string {
  if (result == null) {
    return '0';
  }
  if (typeof result === 'number') {
    return String(result);
  }
  return result.capped ? `${result.count}+` : String(result.count);
}

/** Counts posts by walking existing list pages. Never invents a total the API did not return. */
export async function countPosts(params: Omit<ListPostsParams, 'cursor' | 'limit'>): Promise<CountResult> {
  let count = 0;
  let cursor: string | undefined;

  while (count < POST_COUNT_CAP) {
    const page = await listPosts({ ...params, cursor, limit: 100 });
    const size = page.items?.length ?? 0;
    count += size;
    if (!page.hasMore || !page.nextCursor || size === 0) {
      return { count, capped: false };
    }
    cursor = page.nextCursor;
  }

  return { count, capped: true };
}
