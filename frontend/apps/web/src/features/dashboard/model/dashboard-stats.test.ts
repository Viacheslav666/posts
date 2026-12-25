import { describe, expect, it } from 'vitest';

import { formatCount, summarizeCommunities } from './dashboard-stats';

describe('summarizeCommunities', () => {
  it('counts real channel types and attention statuses', () => {
    expect(
      summarizeCommunities([
        { id: '1', type: 'group', status: 'active' },
        { id: '2', type: 'page', status: 'active' },
        { id: '3', type: 'profile', status: 'reauth_required' },
        { id: '4', type: 'channel', status: 'active' },
        { id: '5', type: 'chat', status: 'no_permissions' },
        { id: '6', type: 'group', status: 'disabled' },
      ]),
    ).toEqual({
      total: 6,
      pages: 2,
      groups: 2,
      channelsAndChats: 2,
      active: 3,
      attention: 2,
    });
  });

  it('returns zeros for an empty list', () => {
    expect(summarizeCommunities([])).toEqual({
      total: 0,
      pages: 0,
      groups: 0,
      channelsAndChats: 0,
      active: 0,
      attention: 0,
    });
  });
});

describe('formatCount', () => {
  it('shows a plus only when the walk hit the technical cap', () => {
    expect(formatCount(12)).toBe('12');
    expect(formatCount({ count: 40, capped: false })).toBe('40');
    expect(formatCount({ count: 3000, capped: true })).toBe('3000+');
  });
});
