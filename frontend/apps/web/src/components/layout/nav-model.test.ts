import { describe, expect, it } from 'vitest';

import type { PermissionAction } from '@/shared/lib/permissions';

import {
  activeChildId,
  buildNav,
  filterNav,
  formatBadge,
  placeMenu,
  searchNav,
  toggleOpenId,
  type NavAccess,
  type NavItem,
} from './nav-model';

const WORKSPACE = 'ws';

function access(granted: PermissionAction[], flags: Partial<NavAccess['flags']> = {}): NavAccess {
  const allow = new Set(granted);
  return {
    can: (action) => allow.has(action),
    flags: {
      suggest: flags.suggest ?? true,
      antispam: flags.antispam ?? true,
      crosspost: flags.crosspost ?? true,
    },
  };
}

const VIEWER: PermissionAction[] = [
  'workspace.view',
  'members.view',
  'projects.view',
  'channels.view',
  'media.view',
  'posts.view',
  'channel_sets.view',
  'calendar.view',
  'analytics.view',
  'ord.view',
  'automations.view',
  'notifications.manage_self',
];

describe('filterNav', () => {
  it('shows Groups in navigation while keeping the old search term', () => {
    const items = filterNav(buildNav(WORKSPACE), access(['channels.view']));
    const groups = items.find((item) => item.id === 'channels');
    expect(groups?.label).toBe('Группы');
    expect(groups?.children?.[0]?.label).toBe('Список групп');
    expect(items.find((item) => item.id === 'communities')).toBeUndefined();
    for (const query of ['группы', 'каналы', 'сообщества']) {
      expect(searchNav(items, query).some((hit) => hit.id === 'channels')).toBe(true);
    }
  });

  it('keeps post creation inside the Posts section', () => {
    const items = filterNav(
      buildNav(WORKSPACE),
      access([...VIEWER, 'posts.create', 'posts.schedule', 'posts.bulk']),
    );
    expect(items.map((item) => item.id)).not.toContain('create-post');
    const posts = items.find((item) => item.id === 'posts');
    expect(posts?.children?.map((child) => child.id)).toContain('posts-create');
    expect(posts?.children?.map((child) => child.id)).not.toContain('posts-schedule');
    expect(posts?.children?.map((child) => child.id)).toContain('posts-collections');
    expect(posts?.children?.map((child) => child.id)).toContain('posts-batch-images');
    expect(items.find((item) => item.id === 'clips')?.children?.map((child) => child.id)).toContain(
      'clips-batch',
    );
    expect(searchNav(items, 'создать пост').some((hit) => hit.id === 'posts' || hit.id === 'posts-create')).toBe(
      true,
    );
  });

  it('hides billing and create actions a viewer cannot use', () => {
    const visible = filterNav(buildNav(WORKSPACE), access(VIEWER));
    const ids = visible.map((item) => item.id);
    expect(ids).not.toContain('billing');
    expect(ids).not.toContain('scripts');
    expect(ids).toContain('bots');
    expect(ids).not.toContain('inbox');
    expect(ids).toContain('messenger');
    expect(visible.find((item) => item.id === 'messenger')?.label).toBe('Сообщения сообществ');
    expect(visible.find((item) => item.id === 'messenger')?.href).toBe('/app/ws/messages');
    expect(ids).not.toContain('suggest');
    expect(ids).toContain('contests');
    expect(ids.indexOf('dashboard')).toBeLessThan(ids.indexOf('analytics'));
    expect(ids.indexOf('contests')).toBeLessThan(ids.indexOf('analytics'));
    expect(ids.indexOf('automations')).toBeGreaterThan(ids.indexOf('analytics'));
    expect(visible.find((item) => item.id === 'automations')?.placement).toBe('bottom');
    expect(visible.find((item) => item.id === 'tools')?.placement).toBe('bottom');
    expect(visible.find((item) => item.id === 'tools')?.label).toBe('Полезные инструменты');
    expect(visible.find((item) => item.id === 'tools')?.children ?? []).toHaveLength(0);
    expect(visible.find((item) => item.id === 'tools')?.href).toBe('/app/ws/tools');
    expect(visible.find((item) => item.id === 'media')?.placement).toBe('bottom');
    expect(visible.find((item) => item.id === 'covers')?.label).toBe('Конструктор обложек');

    const posts = visible.find((item) => item.id === 'posts');
    const childIds = posts?.children?.map((child) => child.id) ?? [];
    expect(childIds).not.toContain('posts-create');
    expect(childIds).not.toContain('posts-schedule');
    expect(childIds).toContain('posts-drafts');

    const ord = visible.find((item) => item.id === 'ord');
    expect(ord?.children?.map((child) => child.id)).not.toContain('ord-reports');
    expect(ord?.children?.map((child) => child.id)).not.toContain('ord-campaigns');
  });

  it('hides flagged automations when the feature is off', () => {
    const visible = filterNav(buildNav(WORKSPACE), access(VIEWER, { suggest: false, antispam: false }));
    expect(visible.map((item) => item.id)).not.toContain('suggest');
    expect(visible.map((item) => item.id)).not.toContain('antispam');
    const automations = visible.find((item) => item.id === 'automations');
    const childIds = automations?.children?.map((child) => child.id) ?? [];
    expect(childIds).toContain('automations-grabber');
    expect(visible.map((item) => item.id)).toContain('autopub');
    expect(visible.find((item) => item.id === 'autopub')?.children?.map((child) => child.id)).toEqual([
      'autopub-modules',
      'autopub-communities',
    ]);
    expect(childIds).not.toContain('automations-suggest');
    expect(childIds).not.toContain('automations-funnels');
  });
});

describe('menu behaviour helpers', () => {
  it('keeps a single open dropdown id', () => {
    expect(toggleOpenId(null, 'posts')).toBe('posts');
    expect(toggleOpenId('posts', 'stories')).toBe('stories');
    expect(toggleOpenId('stories', 'stories')).toBeNull();
  });

  it('searches items and subitems by name and synonym', () => {
    const items = filterNav(
      buildNav(WORKSPACE),
      access([...VIEWER, 'posts.create', 'billing.view', 'automations.manage']),
    );
    const hits = searchNav(items, 'предложка');
    expect(hits.some((hit) => hit.id === 'suggest')).toBe(false);
    const drafts = searchNav(items, 'черновики');
    expect(drafts.some((hit) => hit.parentLabel === 'Посты')).toBe(true);
    expect(drafts.some((hit) => hit.parentLabel === 'Истории')).toBe(true);
  });

  it('places the menu to the left and caps the height at ten rows', () => {
    const placement = placeMenu(
      { top: 100, right: 1000, bottom: 132, left: 760 },
      { width: 1024, height: 200 },
      14,
    );
    expect(placement.left).toBeLessThan(760);
    expect(placement.maxHeight).toBeLessThanOrEqual(10 * 36 + 8);
  });

  it('hides empty badges', () => {
    expect(formatBadge(0)).toBeNull();
    expect(formatBadge(undefined)).toBeNull();
    expect(formatBadge(4)).toBe('4');
    expect(formatBadge(120)).toBe('99+');
  });
});

describe('activeChildId', () => {
  const items = filterNav(
    buildNav(WORKSPACE),
    access([...VIEWER, 'posts.create', 'posts.schedule', 'channels.manage', 'members.invite', 'members.update', 'billing.view', 'ord.reports.run', 'automations.manage', 'media.manage']),
  );

  function childrenOf(id: string) {
    const item = items.find((entry: NavItem) => entry.id === id);
    expect(item?.children?.length).toBeGreaterThan(0);
    return item?.children ?? [];
  }

  function expectOnly(sectionId: string, location: { pathname: string; search?: string; hash?: string }, childId: string) {
    const children = childrenOf(sectionId);
    expect(activeChildId(children, location)).toBe(childId);
    const highlighted = children.filter((child) => activeChildId(children, location) === child.id);
    expect(highlighted).toHaveLength(1);
  }

  it('highlights only the matching posts status and keeps All posts for an empty status', () => {
    expectOnly('posts', { pathname: '/app/ws/posts' }, 'posts-all');
    expectOnly('posts', { pathname: '/app/ws/posts', search: 'status=' }, 'posts-all');
    expectOnly('posts', { pathname: '/app/ws/posts', search: 'status=scheduled' }, 'posts-scheduled');
    expectOnly('posts', { pathname: '/app/ws/posts', search: '?status=published&network=vk' }, 'posts-published');
    expectOnly('posts', { pathname: '/app/ws/posts', search: 'status=draft' }, 'posts-drafts');
    expectOnly('posts', { pathname: '/app/ws/posts', search: 'status=failed' }, 'posts-failed');
    expectOnly('posts', { pathname: '/app/ws/posts/new' }, 'posts-create');
  });

  it('keeps story creation inside the Stories section', () => {
    const visible = filterNav(buildNav(WORKSPACE), access([...VIEWER, 'posts.create', 'posts.schedule']));
    expect(visible.map((item) => item.id)).not.toContain('create-story');
    const stories = visible.find((item) => item.id === 'stories');
    expect(stories?.children?.map((child) => child.id)).toEqual([
      'stories-create',
      'stories-all',
      'stories-scheduled',
      'stories-published',
      'stories-drafts',
      'stories-failed',
    ]);
    expect(stories?.children?.map((child) => child.label)).toEqual([
      'Создать историю',
      'Все истории',
      'Запланированные',
      'Опубликованные',
      'Черновики',
      'Ошибки публикации',
    ]);
    expect(stories?.children?.map((child) => child.id)).not.toContain('story-now');
    expect(stories?.children?.map((child) => child.id)).not.toContain('story-schedule');
    expect(searchNav(visible, 'создать историю').some((hit) => hit.id === 'stories' || hit.id === 'stories-create')).toBe(
      true,
    );
    expect(searchNav(visible, 'история публикаций').some((hit) => hit.id === 'stories-published')).toBe(true);
  });

  it('highlights only the matching stories status', () => {
    expectOnly('stories', { pathname: '/app/ws/stories' }, 'stories-all');
    expectOnly('stories', { pathname: '/app/ws/stories', search: 'status=scheduled' }, 'stories-scheduled');
    expectOnly('stories', { pathname: '/app/ws/stories', search: 'status=published' }, 'stories-published');
    expectOnly('stories', { pathname: '/app/ws/stories', search: 'status=draft' }, 'stories-drafts');
    expectOnly('stories', { pathname: '/app/ws/stories', search: 'status=failed' }, 'stories-failed');
    expectOnly('stories', { pathname: '/app/ws/stories/new' }, 'stories-create');
  });

  it('highlights one child in groups, contests, analytics and autopub', () => {
    expectOnly('channels', { pathname: '/app/ws/channels' }, 'channels-list');
    expectOnly('channels', { pathname: '/app/ws/channels', search: 'tab=sets' }, 'channels-sets');
    expectOnly('channels', { pathname: '/app/ws/channels/connect' }, 'channels-connect');
    expectOnly('contests', { pathname: '/app/ws/contests' }, 'contests-catalog');
    expectOnly('contests', { pathname: '/app/ws/contests', search: 'tab=catalog' }, 'contests-catalog');
    expectOnly('contests', { pathname: '/app/ws/contests', search: 'tab=mine' }, 'contests-mine');
    expectOnly('analytics', { pathname: '/app/ws/analytics' }, 'analytics-summary');
    expectOnly('autopub', { pathname: '/app/ws/autopub/modules' }, 'autopub-modules');
    expectOnly('autopub', { pathname: '/app/ws/autopub/communities' }, 'autopub-communities');
  });

  it('highlights one child in automations, grabber, antispam, bots, ord, media, team, account and billing', () => {
    expectOnly('automations', { pathname: '/app/ws/automations' }, 'automations-scenarios');
    expectOnly('automations', { pathname: '/app/ws/automations/grabber' }, 'automations-grabber');
    expectOnly('grabber', { pathname: '/app/ws/automations/grabber' }, 'grabber-sources');
    expect(childrenOf('grabber').find((child) => child.id === 'grabber-sources')?.label).toBe('Создать граббер');
    expectOnly('grabber', { pathname: '/app/ws/automations/grabber', search: 'tab=queue' }, 'grabber-jobs');
    expectOnly('grabber', { pathname: '/app/ws/automations/grabber/archive' }, 'grabber-archive');
    expectOnly('antispam', { pathname: '/app/ws/automations/antispam' }, 'antispam-events');
    expectOnly('crosspost', { pathname: '/app/ws/automations/crosspost' }, 'crosspost-rules');
    expectOnly('bots', { pathname: '/app/ws/bots' }, 'bots-types');
    expectOnly('bots', { pathname: '/app/ws/bots', search: 'tab=connected' }, 'bots-connected');
    expectOnly('ord', { pathname: '/app/ws/ord' }, 'ord-marking');
    expectOnly('ord', { pathname: '/app/ws/ord', search: 'tab=connection' }, 'ord-marking');
    expectOnly('ord', { pathname: '/app/ws/ord', search: 'tab=reports' }, 'ord-reports');
    expectOnly('media', { pathname: '/app/ws/media' }, 'media-files');
    expectOnly('team', { pathname: '/app/ws/team' }, 'team-members');
    expectOnly('team', { pathname: '/app/ws/team', search: 'tab=members' }, 'team-members');
    expectOnly('team', { pathname: '/app/ws/team', search: 'tab=invitations' }, 'team-invites');
    expectOnly('account', { pathname: '/app/ws/account' }, 'account-payments');
    expectOnly('account', { pathname: '/app/ws/account', search: 'tab=plans' }, 'account-plans');
    expectOnly('account', { pathname: '/app/ws/account', search: 'tab=settings' }, 'account-settings');
    expectOnly('billing', { pathname: '/app/ws/billing' }, 'billing-plan');
    expectOnly('billing', { pathname: '/app/ws/billing', hash: '#billing-payments' }, 'billing-payments');
    expectOnly('billing', { pathname: '/app/ws/billing', hash: '#billing-documents' }, 'billing-docs');
    expect(items.find((item) => item.id === 'tools')?.children ?? []).toHaveLength(0);
    expectOnly('projects', { pathname: '/app/ws/projects' }, 'projects-list');
  });
});
