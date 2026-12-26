import { describe, expect, it } from 'vitest';

import { channelTypeLabel, isPersonalPage } from './channel-type-label';

describe('channelTypeLabel', () => {
  it('names a personal VK page separately from a community', () => {
    expect(channelTypeLabel('profile')).toBe('Личная страница');
    expect(channelTypeLabel('page')).toBe('Публичная страница');
    expect(channelTypeLabel('group')).toBe('Группа');
    expect(isPersonalPage('profile')).toBe(true);
    expect(isPersonalPage('group')).toBe(false);
  });
});
