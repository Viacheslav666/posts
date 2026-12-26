export const BATCH_MEDIA_LIMIT = 50;
export const BATCH_CHANNEL_LIMIT = 50;
export const MAX_IMAGES_PER_POST = 10;
export const UPLOAD_CONCURRENCY = 2;
export const CREATE_PAUSE_MS = 180;

export type IntervalPreset = '30' | '60' | '120' | 'custom';

export function ruPlural(count: number, one: string, few: string, many: string): string {
  const abs = Math.abs(count);
  const mod10 = abs % 10;
  const mod100 = abs % 100;
  if (mod100 >= 11 && mod100 <= 14) {
    return many;
  }
  if (mod10 === 1) {
    return one;
  }
  if (mod10 >= 2 && mod10 <= 4) {
    return few;
  }
  return many;
}

export function pagesCountLabel(count: number): string {
  return `${count} ${ruPlural(count, 'страница', 'страницы', 'страниц')}`;
}

export function setsCountLabel(count: number): string {
  return `${count} ${ruPlural(count, 'набор', 'набора', 'наборов')}`;
}

export function chunkItems<T>(items: T[], size: number): T[][] {
  const chunkSize = Math.max(1, size);
  const chunks: T[][] = [];
  for (let i = 0; i < items.length; i += chunkSize) {
    chunks.push(items.slice(i, i + chunkSize));
  }
  return chunks;
}

export function resolveStepMinutes(preset: IntervalPreset, customMinutes: number): number {
  if (preset === 'custom') {
    return Math.max(0, Math.floor(customMinutes) || 0);
  }
  return Number(preset);
}

export function scheduledAtForIndex(startIso: string, index: number, stepMinutes: number): string {
  const start = new Date(startIso).getTime();
  return new Date(start + index * stepMinutes * 60_000).toISOString();
}

export function sleep(ms: number): Promise<void> {
  if (ms <= 0) {
    return Promise.resolve();
  }
  return new Promise((resolve) => {
    setTimeout(resolve, ms);
  });
}

export function uniqueIds(ids: string[]): string[] {
  return [...new Set(ids.filter(Boolean))];
}
