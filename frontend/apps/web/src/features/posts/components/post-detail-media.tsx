'use client';

import type { Post } from '@posts/api-client';
import { useQueries } from '@tanstack/react-query';
import { ExternalLink, FileText, Film, Image as ImageIcon, Play } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { useState } from 'react';

import { getMedia } from '@/features/media/api/media-api';
import { hasPlayback, MediaPlayback } from '@/features/media/components/media-playback';
import { MediaPreview } from '@/features/media/components/media-preview';
import type { MediaLibraryItem } from '@/features/media/model/types';
import { queryKeys } from '@/shared/api-client';

import {
  attachmentKind,
  collectPostMedia,
  externalUrlKind,
  isHttpUrl,
} from '../lib/post-detail-media';

type PostDetailMediaProps = {
  workspaceId: string;
  post: Post;
};

type Lightbox = {
  src: string;
  alt: string;
};

function AttachmentCard({
  title,
  subtitle,
  kind,
  href,
}: {
  title: string;
  subtitle: string;
  kind: 'photo' | 'video' | 'doc' | 'link' | 'other';
  href?: string;
}) {
  const Icon = kind === 'video' ? Film : kind === 'doc' ? FileText : kind === 'link' ? ExternalLink : ImageIcon;
  const body = (
    <>
      <span className="flex h-24 items-center justify-center bg-muted/50 text-muted-foreground">
        <Icon className="h-8 w-8" aria-hidden />
      </span>
      <span className="block truncate px-2 py-2 text-xs font-medium">{title}</span>
      <span className="block truncate px-2 pb-2 text-[11px] text-muted-foreground">{subtitle}</span>
    </>
  );
  if (href) {
    return (
      <a
        href={href}
        target="_blank"
        rel="noreferrer"
        className="overflow-hidden rounded-md border border-border bg-card text-left hover:border-primary"
        data-testid="post-detail-attachment-card"
      >
        {body}
      </a>
    );
  }
  return (
    <div
      className="overflow-hidden rounded-md border border-border bg-card"
      data-testid="post-detail-attachment-card"
    >
      {body}
    </div>
  );
}

export function PostDetailMedia({ workspaceId, post }: PostDetailMediaProps) {
  const t = useTranslations('posts.detail');
  const collected = collectPostMedia(post);
  const [lightbox, setLightbox] = useState<Lightbox | null>(null);
  const mediaQueries = useQueries({
    queries: collected.mediaIds.map((mediaId) => ({
      queryKey: queryKeys.media.detail(workspaceId, mediaId),
      queryFn: () => getMedia(mediaId),
    })),
  });

  if (collected.mediaIds.length === 0 && collected.attachments.length === 0) {
    return null;
  }

  const photos: Array<{ key: string; src: string; alt: string }> = [];
  const videos: Array<{ key: string; asset?: MediaLibraryItem; src?: string; poster?: string; label: string }> = [];
  const cards: Array<{
    key: string;
    title: string;
    subtitle: string;
    kind: 'photo' | 'video' | 'doc' | 'link' | 'other';
    href?: string;
  }> = [];

  collected.mediaIds.forEach((mediaId, index) => {
    const query = mediaQueries[index];
    const asset = query?.data;
    if (!asset) {
      cards.push({
        key: `media-${mediaId}`,
        title: query?.isError ? t('mediaUnavailable') : t('mediaLoading'),
        subtitle: mediaId,
        kind: 'other',
      });
      return;
    }
    const label = asset.filename ?? mediaId;
    if (asset.kind === 'video' || asset.kind === 'clip') {
      videos.push({
        key: `media-${mediaId}`,
        asset,
        src: asset.playbackUrl || undefined,
        poster: asset.previewUrl,
        label,
      });
      return;
    }
    if (asset.kind === 'image' && asset.previewUrl) {
      photos.push({ key: `media-${mediaId}`, src: asset.previewUrl, alt: label });
      return;
    }
    cards.push({
      key: `media-${mediaId}`,
      title: label,
      subtitle: asset.kind ?? t('mediaFile'),
      kind: asset.kind === 'doc' ? 'doc' : 'other',
    });
  });

  for (const token of collected.attachments) {
    if (isHttpUrl(token)) {
      const kind = externalUrlKind(token);
      if (kind === 'image') {
        photos.push({ key: `url-${token}`, src: token, alt: token });
        continue;
      }
      if (kind === 'video') {
        videos.push({ key: `url-${token}`, src: token, label: token });
        continue;
      }
      cards.push({
        key: `url-${token}`,
        title: token,
        subtitle: t('mediaExternal'),
        kind: 'link',
        href: token,
      });
      continue;
    }
    const kind = attachmentKind(token);
    cards.push({
      key: `token-${token}`,
      title: token,
      subtitle:
        kind === 'photo'
          ? t('mediaPhoto')
          : kind === 'video'
            ? t('mediaVideo')
            : kind === 'doc'
              ? t('mediaDoc')
              : t('mediaAttachment'),
      kind,
    });
  }

  return (
    <section className="space-y-3" data-testid="post-detail-media" aria-label={t('media')}>
      {photos.length > 0 ? (
        <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3" data-testid="post-detail-photo-grid">
          {photos.map((photo) => (
            <li key={photo.key}>
              <button
                type="button"
                className="relative block aspect-square w-full overflow-hidden rounded-md border border-border bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                onClick={() => setLightbox({ src: photo.src, alt: photo.alt })}
                aria-label={t('openPhoto', { name: photo.alt })}
                data-testid="post-detail-photo"
              >
                <MediaPreview previewUrl={photo.src} kind="image" />
              </button>
            </li>
          ))}
        </ul>
      ) : null}

      {videos.map((video) => (
        <div
          key={video.key}
          className="overflow-hidden rounded-md border border-border bg-card"
          data-testid="post-detail-video"
        >
          {hasPlayback(video.asset?.kind ?? 'video', video.src) ? (
            <MediaPlayback
              src={video.src}
              poster={video.poster}
              label={video.label}
              className="max-h-80 w-full bg-black object-contain"
            />
          ) : (
            <div className="relative aspect-video bg-muted">
              <MediaPreview previewUrl={video.poster} kind="video" />
              <span
                className="pointer-events-none absolute bottom-2 right-2 inline-flex h-8 w-8 items-center justify-center rounded-full bg-black/70 text-white"
                aria-hidden
              >
                <Play className="h-4 w-4 translate-x-px fill-current" />
              </span>
            </div>
          )}
          <p className="truncate px-3 py-2 text-xs text-muted-foreground">{video.label}</p>
        </div>
      ))}

      {cards.length > 0 ? (
        <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3" data-testid="post-detail-attachment-list">
          {cards.map((card) => (
            <li key={card.key}>
              <AttachmentCard
                title={card.title}
                subtitle={card.subtitle}
                kind={card.kind}
                href={card.href}
              />
            </li>
          ))}
        </ul>
      ) : null}

      {lightbox ? (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-4"
          role="dialog"
          aria-modal="true"
          aria-label={lightbox.alt}
          data-testid="post-detail-photo-lightbox"
          onClick={() => setLightbox(null)}
        >
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img
            src={lightbox.src}
            alt={lightbox.alt}
            className="max-h-full max-w-full rounded-md object-contain"
            onClick={(event) => event.stopPropagation()}
          />
        </div>
      ) : null}
    </section>
  );
}
