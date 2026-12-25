import { describe, expect, it } from 'vitest';

import type { PermissionAction } from '@/shared/lib/permissions';

import {
  activeChildId,
  activeItemId,
  buildNav,
  filterNav,
  formatBadge,
  isNavHrefActive,
  placeMenu,
  searchNav,
  toggleOpenId,
  type NavAccess,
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
    const items = filterNav(buildNav(WORKSPACE), access([...VIEWER, 'posts.create', 'posts.schedule']));
    expect(items.map((item) => item.id)).not.toContain('create-post');
    const posts = items.find((item) => item.id === 'posts');
    expect(posts?.children?.map((child) => child.id)).toContain('posts-create');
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

  it('highlights the current nested page and query filter', () => {
    const items = filterNav(buildNav(WORKSPACE), access([...VIEWER, 'posts.create']));
    expect(activeItemId(items, '/app/ws/tools/wall-audit/findings')).toBe('tools');
    const tools = items.find((item) => item.id === 'tools');
    expect(activeChildId(tools, '/app/ws/tools/wall-audit/findings')).toBe('tools-wall-audit-findings');
    expect(activeChildId(tools, '/app/ws/tools/wall-audit')).toBe('tools-wall-audit');
    expect(activeChildId({ children: tools?.children }, '/app/ws/tools/wall-audit/findings')).toBe(
      'tools-wall-audit-findings',
    );
    expect(isNavHrefActive('/app/ws/posts?status=draft', '/app/ws/posts', 'status=draft')).toBe(true);
    expect(isNavHrefActive('/app/ws/posts', '/app/ws/posts', 'status=draft')).toBe(true);
    const posts = items.find((item) => item.id === 'posts');
    expect(activeChildId(posts, '/app/ws/posts', 'status=draft')).toBe('posts-drafts');
    expect(activeItemId(items, '/app/ws')).toBe('dashboard');
    expect(activeItemId(items, '/app/ws/posts')).toBe('posts');
  });
});
