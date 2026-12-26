import { describe, expect, it } from 'vitest';

import {
  chunkItems,
  pagesCountLabel,
  resolveStepMinutes,
  ruPlural,
  scheduledAtForIndex,
  setsCountLabel,
} from './batch-schedule';

describe('batch schedule helpers', () => {
  it('pluralizes Russian page and set counts', () => {
    expect(pagesCountLabel(1)).toBe('1 страница');
    expect(pagesCountLabel(2)).toBe('2 страницы');
    expect(pagesCountLabel(16)).toBe('16 страниц');
    expect(setsCountLabel(1)).toBe('1 набор');
    expect(setsCountLabel(3)).toBe('3 набора');
    expect(setsCountLabel(5)).toBe('5 наборов');
    expect(ruPlural(21, 'набор', 'набора', 'наборов')).toBe('набор');
  });

  it('groups media and resolves publication intervals', () => {
    expect(chunkItems(['a', 'b', 'c', 'd', 'e'], 2)).toEqual([['a', 'b'], ['c', 'd'], ['e']]);
    expect(resolveStepMinutes('30', 15)).toBe(30);
    expect(resolveStepMinutes('custom', 45)).toBe(45);
    const start = '2026-12-25T10:00:00.000Z';
    expect(scheduledAtForIndex(start, 0, 30)).toBe(start);
    expect(scheduledAtForIndex(start, 2, 30)).toBe('2026-12-25T11:00:00.000Z');
  });
});
