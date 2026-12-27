import type { Post } from '@posts/api-client';

const HTTP_URL = /^https?:\/\/[^\s]+$/i;
const IMAGE_EXT = /\.(avif|gif|jpe?g|png|svg|webp)(?:$|[?#])/i;
const VIDEO_EXT = /\.(m4v|mov|mp4|webm)(?:$|[?#])/i;

export type PostAttachmentKind = 'photo' | 'video' | 'doc' | 'link' | 'other';

export type CollectedPostMedia = {
  mediaIds: string[];
  attachments: string[];
};

function unique(values: Array<string | null | undefined>): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const raw of values) {
    const value = raw?.trim();
    if (!value || seen.has(value)) continue;
    seen.add(value);
    out.push(value);
  }
  return out;
}

/** Media ids and string attachments from the post body and its channel variants. */
export function collectPostMedia(post: Post): CollectedPostMedia {
  const contents = [post.baseContent, ...(post.variants ?? []).map((variant) => variant.content)];
  return {
    mediaIds: unique(contents.flatMap((content) => content?.mediaIds ?? [])),
    attachments: unique(contents.flatMap((content) => content?.stringAttachments ?? [])),
  };
}

export function isHttpUrl(value: string): boolean {
  return HTTP_URL.test(value.trim());
}

export function externalUrlKind(url: string): 'image' | 'video' | 'link' {
  const trimmed = url.trim();
  if (IMAGE_EXT.test(trimmed)) return 'image';
  if (VIDEO_EXT.test(trimmed)) return 'video';
  return 'link';
}

export function attachmentKind(token: string): PostAttachmentKind {
  const value = token.trim();
  if (isHttpUrl(value)) {
    const kind = externalUrlKind(value);
    if (kind === 'image') return 'photo';
    if (kind === 'video') return 'video';
    return 'link';
  }
  const lower = value.toLowerCase();
  if (lower.startsWith('photo') || lower.startsWith('album')) return 'photo';
  if (lower.startsWith('video') || lower.startsWith('clip')) return 'video';
  if (lower.startsWith('doc')) return 'doc';
  return 'other';
}
