import { afterEach, describe, expect, it } from 'vitest';

import {
  SIDEBAR_WIDTH_CSS_VAR,
  SIDEBAR_WIDTH_DEFAULT,
  SIDEBAR_WIDTH_MAX,
  SIDEBAR_WIDTH_MIN,
  SIDEBAR_WIDTH_STORAGE_KEY,
  applySidebarWidth,
  clampSidebarWidth,
  parseSidebarWidth,
  readSidebarWidth,
  resetSidebarWidth,
  writeSidebarWidth,
} from './sidebar-width';

describe('sidebar width', () => {
  afterEach(() => {
    window.localStorage.clear();
    document.documentElement.style.removeProperty(SIDEBAR_WIDTH_CSS_VAR);
  });

  it('clamps values into the allowed range', () => {
    expect(clampSidebarWidth(100)).toBe(SIDEBAR_WIDTH_MIN);
    expect(clampSidebarWidth(900)).toBe(SIDEBAR_WIDTH_MAX);
    expect(clampSidebarWidth(271.6)).toBe(272);
    expect(clampSidebarWidth(Number.NaN)).toBe(SIDEBAR_WIDTH_DEFAULT);
  });

  it('reads a stored width and ignores broken values', () => {
    expect(parseSidebarWidth(null)).toBe(SIDEBAR_WIDTH_DEFAULT);
    expect(parseSidebarWidth('nope')).toBe(SIDEBAR_WIDTH_DEFAULT);
    window.localStorage.setItem(SIDEBAR_WIDTH_STORAGE_KEY, '340');
    expect(readSidebarWidth()).toBe(340);
    window.localStorage.setItem(SIDEBAR_WIDTH_STORAGE_KEY, '12');
    expect(readSidebarWidth()).toBe(SIDEBAR_WIDTH_MIN);
  });

  it('writes, applies and resets the width', () => {
    expect(writeSidebarWidth(300)).toBe(300);
    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBe('300');
    applySidebarWidth(300);
    expect(document.documentElement.style.getPropertyValue(SIDEBAR_WIDTH_CSS_VAR)).toBe('300px');
    expect(resetSidebarWidth()).toBe(SIDEBAR_WIDTH_DEFAULT);
    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBeNull();
    expect(document.documentElement.style.getPropertyValue(SIDEBAR_WIDTH_CSS_VAR)).toBe('');
  });
});
