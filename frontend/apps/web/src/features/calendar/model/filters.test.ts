import { describe, expect, it } from 'vitest';

import {
  applyAdFilter,
  calendarContentKind,
  calendarItemAt,
  channelTitlesForItem,
  isCalendarAdItem,
} from './filters';

describe('calendar filters', () => {
  it('treats ad flag and marking as advertising posts', () => {
    expect(isCalendarAdItem({ ad: true })).toBe(true);
    expect(isCalendarAdItem({ adMarking: { enabled: true } })).toBe(true);
    expect(isCalendarAdItem({ ad: false })).toBe(false);
  });

  it('filters advertising and regular posts', () => {
    const items = [
      { id: 'ad', ad: true },
      { id: 'plain', ad: false },
      { id: 'marked', adMarking: { enabled: true } },
    ];
    expect(applyAdFilter(items, 'ad').map((item) => item.id)).toEqual(['ad', 'marked']);
    expect(applyAdFilter(items, 'regular').map((item) => item.id)).toEqual(['plain']);
    expect(applyAdFilter(items)).toHaveLength(3);
  });

  it('treats missing contentKind as a post and story as a story', () => {
    expect(calendarContentKind({})).toBe('post');
    expect(calendarContentKind({ contentKind: 'post' })).toBe('post');
    expect(calendarContentKind({ contentKind: 'story' })).toBe('story');
  });

  it('places published posts by publishedAt when scheduledAt is missing', () => {
    expect(calendarItemAt({ publishedAt: '2026-12-10T09:30:00Z' })).toBe('2026-12-10T09:30:00Z');
    expect(calendarItemAt({ scheduledAt: '2026-12-11T08:00:00Z' })).toBe('2026-12-11T08:00:00Z');
    expect(
      calendarItemAt({
        publishedAt: '2026-12-10T09:30:00Z',
        scheduledAt: '2026-12-09T09:30:00Z',
      }),
    ).toBe('2026-12-10T09:30:00Z');
  });

  it('resolves group titles from API titles or channel ids', () => {
    const titles = new Map([['ch-1', 'Новости VK']]);
    expect(channelTitlesForItem({ channelTitles: ['Бренд OK'] }, titles)).toEqual(['Бренд OK']);
    expect(channelTitlesForItem({ channelIds: ['ch-1'] }, titles)).toEqual(['Новости VK']);
    expect(
      channelTitlesForItem({ channelIds: ['ch-1', 'ch-2'], channelTitles: [''] }, titles),
    ).toEqual(['Новости VK']);
  });
});
