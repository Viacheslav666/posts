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

export function calendarContentKind(item: { contentKind?: string }): 'post' | 'story' {
  return item.contentKind === 'story' ? 'story' : 'post';
}

export function channelTitlesForItem(
  item: { channelIds?: string[]; channelTitles?: string[] },
  titlesById: Map<string, string>,
): string[] {
  const ids = item.channelIds ?? [];
  const apiTitles = item.channelTitles ?? [];
  if (ids.length === 0) {
    return apiTitles.map((title) => title.trim()).filter(Boolean);
  }
  const resolved: string[] = [];
  for (let index = 0; index < ids.length; index += 1) {
    const fromApi = apiTitles[index]?.trim();
    const fromMap = titlesById.get(ids[index] ?? '')?.trim();
    const title = fromApi || fromMap;
    if (title && !resolved.includes(title)) {
      resolved.push(title);
    }
  }
  if (resolved.length > 0) {
    return resolved;
  }
  return apiTitles.map((title) => title.trim()).filter(Boolean);
}
