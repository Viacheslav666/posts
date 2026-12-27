import { describe, expect, it } from 'vitest';

import {
  defaultPostsFilters,
  filterScheduledTabDefault,
  postsFiltersFromSearchParams,
  postsFiltersToQuery,
  postsFiltersToSearchParams,
} from './filters';

describe('posts filters', () => {
  it('serializes active filters for query keys', () => {
    const query = postsFiltersToQuery({
      ...defaultPostsFilters(),
      status: 'scheduled',
      network: 'vk',
      q: '  digests  ',
      authorId: 'u1',
    });
    expect(query).toMatchObject({
      status: 'scheduled',
      network: 'vk',
      q: 'digests',
      authorId: 'u1',
      sort: 'scheduledAt_desc',
    });
  });

  it('defaults scheduled tab to ascending schedule', () => {
    expect(filterScheduledTabDefault().sort).toBe('scheduledAt_asc');
    expect(filterScheduledTabDefault().status).toBe('scheduled');
  });

  it('reads and writes the posts status query used by the sidebar', () => {
    expect(postsFiltersFromSearchParams(new URLSearchParams('status=draft')).status).toBe('draft');
    expect(postsFiltersFromSearchParams(new URLSearchParams()).status).toBeUndefined();
    expect(postsFiltersToSearchParams({ ...defaultPostsFilters(), status: 'published' }).toString()).toBe(
      'status=published',
    );
  });
});
