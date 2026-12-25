import type { Post } from '@posts/api-client';
import { stripTags, type NetworkId, type TiptapNode } from '@posts/domain';

import { createDefaultPostOptions } from '../model/defaults';
import { EMPTY_DOC, type EditorDraft, type EditorVariant } from '../model/types';

function htmlFromText(text: string | undefined): string {
  return text ?? '';
}

export function textToDoc(text: string | undefined): TiptapNode {
  const value = text ?? '';
  const plain = stripTags(value);
  const lines = plain.split('\n');
  return {
    type: 'doc',
    content: lines.map((line) =>
      line
        ? { type: 'paragraph', content: [{ type: 'text', text: line }] }
        : { type: 'paragraph' },
    ),
  };
}

export function postToDraft(post: Post, workspaceId: string): EditorDraft {
  const defaults = createDefaultPostOptions();
  const text = htmlFromText(post.baseContent?.text);
  const doc = (post.baseContent?.doc as TiptapNode | undefined) ?? textToDoc(text);
  const variants: EditorVariant[] = [];
  const selectedChannelIds: string[] = [];
  for (const variant of post.variants ?? []) {
    if (variant.channelId) {
      selectedChannelIds.push(variant.channelId);
    }
    if (variant.network && variant.network !== 'rutube') {
      const html = variant.content?.text ?? text;
      variants.push({
        network: variant.network as NetworkId,
        overridden: Boolean(html && html !== text),
        html,
        doc: (variant.content?.doc as TiptapNode | undefined) ?? textToDoc(html),
      });
    }
  }
  const firstOptions = post.variants?.[0]?.options;
  return {
    id: post.id ?? 'edit',
    workspaceId,
    updatedAt: post.updatedAt ?? new Date().toISOString(),
    baseHtml: text,
    baseDoc: doc ?? EMPTY_DOC,
    selectedChannelIds,
    variants,
    previewNetwork: 'tg',
    activeVariant: 'base',
    media: (post.baseContent?.mediaIds ?? []).map((mediaId) => ({
      id: mediaId,
      mediaId,
      kind: 'image',
      mime: 'image/jpeg',
      filename: mediaId,
    })),
    stringAttachments: post.baseContent?.stringAttachments ?? [],
    publicationKind: 'post',
    options: {
      ...defaults,
      title: post.title ?? '',
      publishMode: 'schedule',
      scheduledAt: post.scheduledAt ?? defaults.scheduledAt,
      timezone: post.timezone ?? defaults.timezone,
      recurrence: post.recurrence ?? defaults.recurrence,
      stopAt: post.stopAt ?? null,
      removeAfterPublish: Boolean(post.removeAfterPublish),
      deleteTaskAt: post.deleteTaskAt ?? null,
      repost: post.repost ?? null,
      isAd: Boolean(post.ad),
      ad: {
        ...defaults.ad,
        advertiserName: post.adMarking?.advertiserName ?? defaults.ad.advertiserName,
        erid: post.adMarking?.erid,
      },
      variant: {
        ...defaults.variant,
        ...(firstOptions ?? {}),
      },
    },
  };
}
