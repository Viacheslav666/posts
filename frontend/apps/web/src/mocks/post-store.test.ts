import { beforeEach, describe, expect, it } from 'vitest';

import {
  bulkPosts,
  listCalendar,
  listPosts,
  moveCalendarItem,
  POST_IDS,
  resetPostStore,
} from './post-store';
import { PERSONAL_WORKSPACE_ID } from './workspace-store';

describe('post-store MSW', () => {
  beforeEach(() => {
    resetPostStore();
  });

  it('filters posts by status and search', () => {
    const page = listPosts({
      workspaceId: PERSONAL_WORKSPACE_ID,
      status: 'scheduled',
      q: 'дайджест',
    });
    expect(page.items.some((p) => p.id === POST_IDS.morning)).toBe(true);
    expect(page.items.every((p) => p.status === 'scheduled')).toBe(true);
  });

  it('lists calendar items in range and moves with version check', () => {
    const from = new Date(Date.now() - 7 * 86400000).toISOString();
    const to = new Date(Date.now() + 14 * 86400000).toISOString();
    const items = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to });
    expect(items.length).toBeGreaterThan(0);

    const moved = moveCalendarItem(POST_IDS.morning, {
      scheduledAt: new Date(Date.now() + 48 * 3600000).toISOString(),
      version: 1,
    });
    expect(moved && !('conflict' in moved)).toBe(true);

    const conflict = moveCalendarItem(POST_IDS.morning, {
      scheduledAt: new Date().toISOString(),
      version: 1,
    });
    expect(conflict && 'conflict' in conflict).toBe(true);
  });

  it('supports bulk pause', () => {
    const result = bulkPosts({
      action: 'pause',
      postIds: [POST_IDS.morning],
    });
    expect(result.affected).toBe(1);
    const page = listPosts({
      workspaceId: PERSONAL_WORKSPACE_ID,
      status: 'paused',
    });
    expect(page.items.some((p) => p.id === POST_IDS.morning)).toBe(true);
  });

  it('supports bulk duplicate via contracted postsBulk action', () => {
    const before = listPosts({ workspaceId: PERSONAL_WORKSPACE_ID }).items.length;
    const result = bulkPosts({
      action: 'duplicate',
      postIds: [POST_IDS.morning],
    });
    expect(result.affected).toBe(1);
    const after = listPosts({ workspaceId: PERSONAL_WORKSPACE_ID }).items.length;
    expect(after).toBe(before + 1);
  });

  it('returns calendar adMarking and authorId from contract fields', () => {
    const from = new Date(Date.now() - 7 * 86400000).toISOString();
    const to = new Date(Date.now() + 14 * 86400000).toISOString();
    const items = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to });
    const failed = items.find((item) => item.id === POST_IDS.failed);
    expect(failed?.authorId).toBeTruthy();
    expect(failed?.ad).toBe(true);
    expect(failed?.adMarking?.erid).toBe('test-erid-mock-0001');
    expect(failed?.contentKind).toBe('post');
  });

  it('lists published calendar posts and filters advertising items', () => {
    const from = new Date(Date.now() - 7 * 86400000).toISOString();
    const to = new Date(Date.now() + 14 * 86400000).toISOString();
    const items = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to });
    expect(items.some((item) => item.id === POST_IDS.published)).toBe(true);
    const publishedNoSchedule = items.find((item) => item.id === POST_IDS.publishedNoSchedule);
    expect(publishedNoSchedule?.publishedAt).toBeTruthy();
    expect(publishedNoSchedule?.scheduledAt).toBe(publishedNoSchedule?.publishedAt);
    expect(publishedNoSchedule?.channelTitles?.length).toBeGreaterThan(0);

    const ads = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to, ad: true });
    expect(ads.every((item) => item.ad)).toBe(true);
    expect(ads.some((item) => item.id === POST_IDS.failed)).toBe(true);

    const regular = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to, ad: false });
    expect(regular.every((item) => !item.ad)).toBe(true);
    expect(regular.some((item) => item.id === POST_IDS.published)).toBe(true);
  });

  it('includes scheduled stories in the calendar and filters by contentKind', () => {
    const from = new Date(Date.now() - 7 * 86400000).toISOString();
    const to = new Date(Date.now() + 14 * 86400000).toISOString();
    const items = listCalendar({ workspaceId: PERSONAL_WORKSPACE_ID, from, to });
    const story = items.find((item) => item.id === POST_IDS.storyVk);
    expect(story?.contentKind).toBe('story');
    expect(story?.scheduledAt).toBeTruthy();
    expect(story?.status).toBe('scheduled');

    const stories = listCalendar({
      workspaceId: PERSONAL_WORKSPACE_ID,
      from,
      to,
      contentKind: 'story',
    });
    expect(stories.length).toBeGreaterThan(0);
    expect(stories.every((item) => item.contentKind === 'story')).toBe(true);

    const posts = listCalendar({
      workspaceId: PERSONAL_WORKSPACE_ID,
      from,
      to,
      contentKind: 'post',
    });
    expect(posts.every((item) => item.contentKind === 'post')).toBe(true);
    expect(posts.some((item) => item.id === POST_IDS.storyVk)).toBe(false);
  });
});
