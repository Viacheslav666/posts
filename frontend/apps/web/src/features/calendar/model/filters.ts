export type CalendarAdFilter = 'ad' | 'regular';

export type CalendarFiltersState = {
  projectId?: string;
  channelId?: string;
  authorId?: string;
  network?: string;
  status?: string;
  contentKind?: 'post' | 'story';
  adKind?: CalendarAdFilter;
  q?: string;
};

export function emptyCalendarFilters(): CalendarFiltersState {
  return {};
}

export function calendarFiltersActive(filters: CalendarFiltersState): number {
  return Object.values(filters).filter((v) => v !== undefined && v !== '').length;
}

export function applyClientSearch<T extends { title?: string }>(
  items: T[],
  q?: string,
): T[] {
  if (!q?.trim()) return items;
  const needle = q.trim().toLowerCase();
  return items.filter((item) => (item.title ?? '').toLowerCase().includes(needle));
}

export function isCalendarAdItem(item: { ad?: boolean; adMarking?: { enabled?: boolean } | null }): boolean {
  return Boolean(item.ad || item.adMarking?.enabled);
}

export function applyAdFilter<T extends { ad?: boolean; adMarking?: { enabled?: boolean } | null }>(
  items: T[],
  adKind?: CalendarAdFilter,
): T[] {
  if (adKind === 'ad') return items.filter((item) => isCalendarAdItem(item));
  if (adKind === 'regular') return items.filter((item) => !isCalendarAdItem(item));
  return items;
}

export function calendarItemAt(item: { publishedAt?: string; scheduledAt?: string }): string | undefined {
  return item.publishedAt ?? item.scheduledAt;
}

export function channelTitlesForItem(
  item: { channelIds?: string[]; channelTitles?: string[] },
  titlesById: Map<string, string>,
): string[] {
  if (item.channelTitles?.length) return item.channelTitles;
  return (item.channelIds ?? []).map((id) => titlesById.get(id)).filter((title): title is string => Boolean(title));
}
