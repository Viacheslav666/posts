import { getMedia } from '@/features/media/api/media-api';
import type { MediaLibraryItem } from '@/features/media/model/types';

import { sleep } from '../model/batch-schedule';

export async function waitMediaReady(
  mediaId: string,
  options: { attempts?: number; delayMs?: number } = {},
): Promise<MediaLibraryItem> {
  const attempts = options.attempts ?? 40;
  const delayMs = options.delayMs ?? 400;
  let last: MediaLibraryItem | undefined;
  for (let i = 0; i < attempts; i += 1) {
    last = await getMedia(mediaId);
    if (last.status === 'ready') {
      return last;
    }
    if (last.status === 'failed') {
      throw new Error(last.errorMessage || 'media_failed');
    }
    await sleep(delayMs);
  }
  throw new Error(last?.status === 'processing' ? 'media_processing_timeout' : 'media_not_ready');
}
