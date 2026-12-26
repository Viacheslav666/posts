import type { Channel } from '@posts/api-client';

import { batchCreatePosts, createPost } from '@/features/editor/api/posts-api';

import {
  BATCH_CHANNEL_LIMIT,
  BATCH_MEDIA_LIMIT,
  chunkItems,
  CREATE_PAUSE_MS,
  scheduledAtForIndex,
  sleep,
} from '../model/batch-schedule';

export type CreateScheduledBatchInput = {
  workspaceId: string;
  channels: Channel[];
  channelIds: string[];
  groups: string[][];
  text: string;
  scheduledAt: string;
  stepMinutes: number;
  titlePrefix: string;
  pauseMs?: number;
  onProgress?: (done: number, total: number) => void;
};

export type CreateScheduledBatchResult = {
  created: number;
  failed: number;
  postIds: string[];
};

function variantsFor(channels: Channel[], channelIds: string[], mediaIds: string[], text: string) {
  return channelIds
    .map((channelId) => {
      const channel = channels.find((item) => item.id === channelId);
      if (!channel?.network || channel.network === 'rutube') {
        return null;
      }
      return {
        channelId,
        network: channel.network,
        content: { text, mediaIds },
      };
    })
    .filter((item): item is NonNullable<typeof item> => item != null);
}

export async function createScheduledBatch(
  input: CreateScheduledBatchInput,
): Promise<CreateScheduledBatchResult> {
  if (input.channelIds.length === 0) {
    throw new Error('need_channels');
  }
  if (input.channelIds.length > BATCH_CHANNEL_LIMIT) {
    throw new Error('channel_limit');
  }
  if (input.groups.length === 0) {
    throw new Error('need_media');
  }

  const pauseMs = input.pauseMs ?? CREATE_PAUSE_MS;
  const text = input.text.trim();
  const postIds: string[] = [];
  let failed = 0;
  const onePerPost = input.groups.every((group) => group.length === 1);

  if (onePerPost) {
    const mediaIds = input.groups.map((group) => group[0]!);
    const chunks = chunkItems(mediaIds, BATCH_MEDIA_LIMIT);
    let createdIndex = 0;
    for (let chunkIndex = 0; chunkIndex < chunks.length; chunkIndex += 1) {
      const chunk = chunks[chunkIndex]!;
      const chunkStart = scheduledAtForIndex(
        input.scheduledAt,
        createdIndex,
        input.stepMinutes,
      );
      const result = await batchCreatePosts(
        {
          workspaceId: input.workspaceId,
          channelIds: input.channelIds,
          mediaIds: chunk,
          scheduledAt: chunkStart,
          stepMinutes: input.stepMinutes,
          timezone: 'Europe/Moscow',
          text: text || undefined,
        },
        crypto.randomUUID(),
      );
      postIds.push(...(result.postIds ?? []));
      failed += result.failures?.length ?? 0;
      createdIndex += chunk.length;
      input.onProgress?.(Math.min(createdIndex, mediaIds.length), mediaIds.length);
      if (pauseMs > 0 && chunkIndex < chunks.length - 1) {
        await sleep(pauseMs);
      }
    }
    return { created: postIds.length, failed, postIds };
  }

  for (let i = 0; i < input.groups.length; i += 1) {
    const mediaIds = input.groups[i]!;
    const scheduledAt = scheduledAtForIndex(input.scheduledAt, i, input.stepMinutes);
    try {
      const variants = variantsFor(input.channels, input.channelIds, mediaIds, text);
      if (variants.length === 0) {
        throw new Error('need_channels');
      }
      const post = await createPost({
        workspaceId: input.workspaceId,
        title: (text || `${input.titlePrefix} ${i + 1}`).slice(0, 80),
        baseContent: { text, mediaIds },
        scheduledAt,
        timezone: 'Europe/Moscow',
        contentKind: 'post',
        variants,
      });
      if (post.id) {
        postIds.push(post.id);
      }
    } catch {
      failed += 1;
    }
    input.onProgress?.(i + 1, input.groups.length);
    if (pauseMs > 0 && i < input.groups.length - 1) {
      await sleep(pauseMs);
    }
  }

  return { created: postIds.length, failed, postIds };
}
