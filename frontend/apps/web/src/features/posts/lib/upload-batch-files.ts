import { completeUpload, createUpload, presignUploadPart } from '@/features/media/api/media-api';
import { kindFromMime } from '@/features/media/lib/kind-from-mime';
import {
  resolveUploadSession,
  sha256Hex,
  uploadMultipart,
} from '@/features/media/lib/multipart-uploader';
import { isSupportedUploadMime, resolveUploadMime } from '@/features/media/lib/upload-mime';
import type { MediaKind } from '@/features/media/model/types';

import { sleep, UPLOAD_CONCURRENCY } from '../model/batch-schedule';
import { waitMediaReady } from './wait-media-ready';

export type BatchUploadItem = {
  localId: string;
  file: File;
  status: 'queued' | 'uploading' | 'ready' | 'failed';
  progress: number;
  mediaId?: string;
  error?: string;
};

export type UploadBatchFilesOptions = {
  workspaceId: string;
  files: File[];
  preferredKind?: MediaKind;
  accept: (file: File) => boolean;
  concurrency?: number;
  pauseMs?: number;
  waitDelayMs?: number;
  onUpdate: (items: BatchUploadItem[]) => void;
};

function localId(): string {
  return `local-${crypto.randomUUID()}`;
}

async function uploadOne(
  workspaceId: string,
  item: BatchUploadItem,
  preferredKind: MediaKind | undefined,
  waitDelayMs: number,
  patch: (partial: Partial<BatchUploadItem>) => void,
): Promise<void> {
  const mime = resolveUploadMime(item.file);
  if (!isSupportedUploadMime(mime)) {
    patch({ status: 'failed', error: 'unsupported_format' });
    return;
  }
  const mimeKind = kindFromMime(mime);
  const kind =
    preferredKind === 'clip' && mimeKind === 'video'
      ? 'clip'
      : preferredKind && preferredKind !== 'clip'
        ? preferredKind
        : mimeKind;

  patch({ status: 'uploading', progress: 0 });
  const sha256 = await sha256Hex(item.file);
  const sessionResponse = await createUpload({
    workspaceId,
    kind,
    mime,
    sizeBytes: item.file.size,
    filename: item.file.name,
    sha256,
  });
  const session = resolveUploadSession(sessionResponse, mime);
  const mediaId = session.mediaId;
  patch({ mediaId, progress: 0.05 });

  const completed = await uploadMultipart({
    file: item.file,
    session,
    refreshPartUrl: session.uploadId
      ? async (partNumber) => {
          const part = await presignUploadPart(mediaId, partNumber);
          if (!part.url) {
            throw new Error('missing_part_url');
          }
          return part.url;
        }
      : undefined,
    onProgress: (progress) => {
      patch({ progress: Math.max(0.05, progress.ratio) });
    },
  });

  await completeUpload(
    mediaId,
    completed.uploadId ? { uploadId: completed.uploadId, etags: completed.etags } : {},
  );
  await waitMediaReady(mediaId, { delayMs: waitDelayMs });
  patch({ status: 'ready', progress: 1, mediaId });
}

export async function uploadBatchFiles(options: UploadBatchFilesOptions): Promise<BatchUploadItem[]> {
  const items: BatchUploadItem[] = options.files.map((file) => ({
    localId: localId(),
    file,
    status: options.accept(file) ? 'queued' : 'failed',
    progress: 0,
    error: options.accept(file) ? undefined : 'unsupported_format',
  }));
  options.onUpdate([...items]);

  const queue = items.filter((item) => item.status === 'queued');
  const concurrency = Math.max(1, options.concurrency ?? UPLOAD_CONCURRENCY);
  const pauseMs = options.pauseMs ?? 160;
  const waitDelayMs = options.waitDelayMs ?? 400;
  let cursor = 0;

  const worker = async () => {
    while (cursor < queue.length) {
      const index = cursor;
      cursor += 1;
      const item = queue[index]!;
      const patch = (partial: Partial<BatchUploadItem>) => {
        Object.assign(item, partial);
        options.onUpdate([...items]);
      };
      try {
        await uploadOne(options.workspaceId, item, options.preferredKind, waitDelayMs, patch);
      } catch (error) {
        patch({
          status: 'failed',
          error: error instanceof Error ? error.message : 'upload_failed',
        });
      }
      if (pauseMs > 0 && cursor < queue.length) {
        await sleep(pauseMs);
      }
    }
  };

  await Promise.all(Array.from({ length: Math.min(concurrency, queue.length) }, () => worker()));
  return items;
}
