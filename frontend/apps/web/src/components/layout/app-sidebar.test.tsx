import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '@/test/render';

import { AppSidebar } from './app-sidebar';
import {
  SIDEBAR_WIDTH_CSS_VAR,
  SIDEBAR_WIDTH_DEFAULT,
  SIDEBAR_WIDTH_MAX,
  SIDEBAR_WIDTH_MIN,
  SIDEBAR_WIDTH_STORAGE_KEY,
} from './sidebar-width';

function firePointer(target: Element | Window, type: string, clientX: number) {
  const event = new Event(type, { bubbles: true, cancelable: true });
  Object.defineProperties(event, {
    button: { value: 0 },
    buttons: { value: type === 'pointerup' ? 0 : 1 },
    clientX: { value: clientX },
    pointerId: { value: 1 },
  });
  fireEvent(target, event);
}

const granted = new Set<string>();
let pathname = '/app/ws/posts';
let search = '';

vi.mock('next/navigation', () => ({
  usePathname: () => pathname,
  useSearchParams: () => new URLSearchParams(search),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: 'ws' }),
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: string) => granted.has(action),
}));

vi.mock('@/shared/hooks/use-me', () => ({
  useMe: () => ({
    data: {
      name: 'Никита Галкин',
      email: 'nikita@posts.app',
      loginMethod: 'vk',
      avatarUrl: 'https://sun.vk.example/a.jpg',
      memberships: [
        { workspaceId: 'ws', workspaceName: 'Личное', role: 'owner' },
        { workspaceId: 'ws2', workspaceName: 'Второе', role: 'admin' },
      ],
      features: {
        'automation.suggest': true,
        'automation.antispam': true,
        'automation.crosspost': true,
      },
    },
    isLoading: false,
  }),
}));

vi.mock('./use-nav-badges', () => ({
  useNavBadges: () => ({ suggest: 4 }),
}));

const ALL = [
  'workspace.view',
  'workspace.update',
  'members.view',
  'members.invite',
  'members.update',
  'projects.manage',
  'projects.view',
  'billing.view',
  'channels.view',
  'channels.manage',
  'media.view',
  'media.manage',
  'posts.view',
  'posts.create',
  'posts.schedule',
  'posts.bulk',
  'channel_sets.view',
  'calendar.view',
  'analytics.view',
  'ord.view',
  'ord.reports.run',
  'automations.view',
  'automations.manage',
  'notifications.manage_self',
];

async function waitForCollapsed() {
  await waitFor(() => {
    expect(screen.getByTestId('app-sidebar')).toHaveAttribute('data-collapsed', 'true');
  });
}

describe('AppSidebar', () => {
  beforeEach(() => {
    granted.clear();
    for (const action of ALL) {
      granted.add(action);
    }
    window.localStorage.clear();
    pathname = '/app/ws/posts';
    search = '';
    window.location.hash = '';
    document.documentElement.style.removeProperty(SIDEBAR_WIDTH_CSS_VAR);
  });

  it('opens one accordion at a time and closes it on Escape', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    expect(screen.getByRole('list', { name: 'Посты' })).toBeInTheDocument();
    expect(screen.getByTestId('nav-accordion-posts')).toBeInTheDocument();
    expect(screen.getByTestId('app-sidebar').querySelector('nav')).toContainElement(
      screen.getByTestId('nav-child-posts-all'),
    );

    await user.click(screen.getByTestId('nav-chevron-stories'));
    expect(screen.queryByRole('list', { name: 'Посты' })).not.toBeInTheDocument();
    expect(screen.getByRole('list', { name: 'Истории' })).toBeInTheDocument();
    expect(screen.getByTestId('nav-chevron-stories').querySelector('svg')).toHaveClass('rotate-90');

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('list', { name: 'Истории' })).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-suggest')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-create-post')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-communities')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-dashboard')).toBeInTheDocument();
    expect(screen.getByTestId('nav-p0')).not.toContainElement(screen.getByTestId('nav-item-dashboard'));
    expect(screen.queryByTestId('nav-search')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-quick-actions')).not.toBeInTheDocument();
    expect(screen.queryByText('Поиск')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-posts')).toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-create-story')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-stories')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-contests')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-channels')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-covers')).toBeInTheDocument();
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-automations'));
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-tools'));
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-media'));
    expect(screen.getByTestId('nav-item-tools')).toHaveTextContent('Полезные инструменты');
  });

  it('highlights only the current posts submenu item for the active status query', () => {
    const { unmount } = renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getByTestId('nav-child-posts-all')).toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-scheduled')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-published')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-drafts')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-failed')).not.toHaveClass('bg-primary/10');
    unmount();

    search = 'status=scheduled';
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getByTestId('nav-child-posts-scheduled')).toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-all')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-published')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-drafts')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-posts-failed')).not.toHaveClass('bg-primary/10');
  });

  it('collapses the sidebar to icons and restores it from localStorage', async () => {
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(<AppSidebar workspaceId="ws" />);

    expect(screen.getByTestId('app-sidebar')).toHaveAttribute('data-collapsed', 'false');
    expect(screen.getByTestId('nav-item-dashboard')).toHaveAttribute('title', 'Дашборд');
    await user.click(screen.getByTestId('sidebar-collapse-toggle'));

    expect(screen.getByTestId('app-sidebar')).toHaveAttribute('data-collapsed', 'true');
    expect(screen.getByTestId('app-sidebar')).toHaveClass('w-16');
    expect(screen.getByTestId('nav-item-dashboard')).toHaveAttribute('title', 'Дашборд');
    expect(screen.queryByTestId('nav-pin-dashboard')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-dashboard').querySelector('.sr-only')).toHaveTextContent('Дашборд');
    expect(window.localStorage.getItem('posts:sidebar-collapsed')).toBe('1');

    unmount();
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    await waitForCollapsed();
    expect(screen.getByTestId('sidebar-collapse-toggle')).toHaveAttribute(
      'aria-label',
      'Развернуть меню',
    );

    await user.click(screen.getByTestId('sidebar-collapse-toggle'));
    expect(screen.getByTestId('app-sidebar')).toHaveAttribute('data-collapsed', 'false');
    expect(window.localStorage.getItem('posts:sidebar-collapsed')).toBe('0');
  });

  it('filters items and subitems the role cannot access', async () => {
    granted.delete('billing.view');
    granted.delete('posts.create');
    granted.delete('posts.schedule');
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    expect(screen.queryByTestId('nav-item-billing')).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: 'Создать пост' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Черновики' })).toBeInTheDocument();
  });

  it('shows the account trigger with a name and login method', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    const trigger = screen.getByTestId('user-account-menu-trigger');
    expect(trigger).toHaveAttribute('aria-label', 'Никита Галкин · VK');
    expect(screen.getByTestId('user-account-name')).toHaveTextContent('Никита Галкин');
    await user.click(trigger);
    expect(screen.getByRole('menuitem', { name: 'Сменить пространство' })).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: 'Выйти' })).toBeInTheDocument();
  });

  it('shows personal cabinet, full name and subscription status under the avatar', () => {
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getAllByText('Никита Галкин')).toHaveLength(1);
    expect(screen.getByTestId('user-account-name')).toHaveTextContent('Никита Галкин');
    expect(screen.getByTestId('user-account-name').className).toContain('whitespace-normal');
    expect(screen.getByTestId('user-account-name').className).not.toContain('truncate');
    expect(screen.getByTestId('nav-item-account')).toHaveAttribute('href', '/app/ws/account');
    expect(screen.getByTestId('sidebar-subscription-status').textContent).toBeTruthy();
    expect(screen.getByTestId('sidebar-subscription-status').className).toContain('whitespace-normal');
    expect(screen.getByTestId('sidebar-subscription-status').className).not.toContain('truncate');
    expect(screen.queryByTestId('nav-item-settings')).not.toBeInTheDocument();
  });

  it('places dashboard under personal cabinet without a favorite star', () => {
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    const account = screen.getByTestId('nav-item-account');
    const dashboard = screen.getByTestId('nav-item-dashboard');
    const nav = screen.getByTestId('app-sidebar').querySelector('nav');

    expect(account.compareDocumentPosition(dashboard) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(nav?.contains(dashboard)).toBe(false);
    expect(dashboard).toHaveTextContent('Дашборд');
    expect(dashboard.className).toBe(account.className);
    expect(screen.queryByTestId('nav-pin-dashboard')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-p0')).not.toContainElement(dashboard);
  });

  it('expands submenu items under the parent and keeps a flyout when the sidebar is collapsed', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    await user.click(screen.getByTestId('nav-item-stories'));
    const storiesMenu = screen.getByRole('list', { name: 'Истории' });
    const storiesItem = screen.getByTestId('nav-item-stories');
    expect(storiesItem.compareDocumentPosition(storiesMenu) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByTestId('app-sidebar')).toContainElement(storiesMenu);
    expect(screen.queryByTestId('nav-menu-Истории')).not.toBeInTheDocument();

    await user.click(screen.getByTestId('sidebar-collapse-toggle'));
    expect(screen.queryByRole('list', { name: 'Истории' })).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-chevron-stories')).not.toBeInTheDocument();

    await user.click(screen.getByTestId('nav-item-stories'));
    const flyout = screen.getByTestId('nav-menu-Истории');
    expect(flyout).toBeInTheDocument();
    expect(screen.getByTestId('app-sidebar').contains(flyout)).toBe(false);
    expect(screen.getByTestId('nav-child-stories-create')).toBeInTheDocument();
    expect(screen.queryByTestId('nav-child-story-now')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-child-story-schedule')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-child-stories-all')).toBeInTheDocument();
    expect(screen.getByTestId('nav-child-stories-scheduled')).toBeInTheDocument();
    expect(screen.getByTestId('nav-child-stories-published')).toBeInTheDocument();
    expect(screen.getByTestId('nav-child-stories-drafts')).toBeInTheDocument();
    expect(screen.getByTestId('nav-child-stories-failed')).toBeInTheDocument();
    expect(screen.queryByTestId('nav-child-story-drafts')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-child-story-history')).not.toBeInTheDocument();
  });

  it('highlights only the current stories submenu item for the active status query', () => {
    pathname = '/app/ws/stories';
    const { unmount } = renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getByTestId('nav-child-stories-all')).toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-create')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-scheduled')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-published')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-drafts')).not.toHaveClass('bg-primary/10');
    unmount();

    search = 'status=published';
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getByTestId('nav-child-stories-published')).toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-all')).not.toHaveClass('bg-primary/10');
    expect(screen.getByTestId('nav-child-stories-drafts')).not.toHaveClass('bg-primary/10');
  });

  it('opens useful tools as a direct link without a submenu', async () => {
    const user = userEvent.setup();
    pathname = '/app/ws/tools/wall-audit/findings';
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    expect(screen.getByTestId('nav-item-tools')).toHaveAttribute('href', '/app/ws/tools');
    expect(screen.queryByTestId('nav-chevron-tools')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-accordion-tools')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-child-tools-wall-audit-findings')).not.toBeInTheDocument();
    await user.click(screen.getByTestId('nav-item-posts'));
    expect(screen.queryByTestId('nav-child-posts-schedule')).not.toBeInTheDocument();
    await user.click(screen.getByTestId('nav-item-channels'));
    expect(screen.getByTestId('nav-child-channels-sets')).toHaveAttribute('href', '/app/ws/channels?tab=sets');
    expect(screen.getByTestId('nav-child-channels-sets')).toHaveTextContent('Наборы');
    await user.click(screen.getByTestId('nav-item-grabber'));
    expect(screen.getByTestId('nav-child-grabber-sources')).toHaveTextContent('Создать граббер');
  });

  it('places the workspace switcher in the sidebar footer and keeps a compact icon when collapsed', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    const sidebar = screen.getByTestId('app-sidebar');
    const footer = screen.getByTestId('sidebar-workspace-footer');
    const nav = sidebar.querySelector('nav');
    expect(nav).toBeTruthy();
    expect(footer.compareDocumentPosition(nav as Node) & Node.DOCUMENT_POSITION_PRECEDING).toBeTruthy();
    expect(footer).toContainElement(screen.getByTestId('workspace-switcher'));
    expect(screen.getByText('Пространство')).toBeInTheDocument();
    expect(screen.getByTestId('create-workspace-open')).toHaveTextContent('Создать пространство');
    expect(screen.queryByTestId('workspace-switcher-compact')).not.toBeInTheDocument();

    await user.click(screen.getByTestId('sidebar-collapse-toggle'));
    const compact = screen.getByTestId('workspace-switcher-compact');
    expect(compact).toHaveAttribute('title', 'Пространство: Личное');
    expect(screen.queryByText('Создать пространство')).not.toBeInTheDocument();

    await user.click(compact);
    expect(screen.getByTestId('workspace-switcher-menu')).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: 'Второе' })).toBeInTheDocument();
    expect(screen.getByTestId('create-workspace-open')).toHaveTextContent('Создать пространство');
  });

  it('wraps long menu labels instead of truncating them', () => {
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    for (const testId of ['nav-item-messenger', 'nav-item-covers', 'nav-item-tools']) {
      const label = screen.getByTestId(testId).querySelector('span');
      expect(label?.className).toContain('whitespace-normal');
      expect(label?.className).toContain('break-words');
      expect(label?.className).not.toContain('truncate');
    }
    expect(screen.getByTestId('nav-item-messenger')).toHaveTextContent('Сообщения сообществ');
    expect(screen.getByTestId('nav-item-covers')).toHaveTextContent('Конструктор обложек');
    expect(screen.getByTestId('nav-item-tools')).toHaveTextContent('Полезные инструменты');
  });

  it('resizes the desktop sidebar, clamps the range and stores the width', () => {
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    const handle = screen.getByTestId('sidebar-resize-handle');
    expect(handle).toHaveAttribute('aria-valuemin', String(SIDEBAR_WIDTH_MIN));
    expect(handle).toHaveAttribute('aria-valuemax', String(SIDEBAR_WIDTH_MAX));

    firePointer(handle, 'pointerdown', SIDEBAR_WIDTH_DEFAULT);
    firePointer(window, 'pointermove', SIDEBAR_WIDTH_DEFAULT + 48);
    firePointer(window, 'pointerup', SIDEBAR_WIDTH_DEFAULT + 48);

    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBe('320');
    expect(document.documentElement.style.getPropertyValue(SIDEBAR_WIDTH_CSS_VAR)).toBe('320px');
    expect(handle).toHaveAttribute('aria-valuenow', '320');

    firePointer(handle, 'pointerdown', 320);
    firePointer(window, 'pointermove', 20);
    firePointer(window, 'pointerup', 20);
    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBe(String(SIDEBAR_WIDTH_MIN));

    firePointer(handle, 'pointerdown', SIDEBAR_WIDTH_MIN);
    firePointer(window, 'pointermove', 900);
    firePointer(window, 'pointerup', 900);
    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBe(String(SIDEBAR_WIDTH_MAX));
  });

  it('restores a stored width and resets it on double click', async () => {
    window.localStorage.setItem(SIDEBAR_WIDTH_STORAGE_KEY, '340');
    renderWithProviders(<AppSidebar workspaceId="ws" />);
    const handle = screen.getByTestId('sidebar-resize-handle');

    await waitFor(() => {
      expect(handle).toHaveAttribute('aria-valuenow', '340');
    });
    expect(document.documentElement.style.getPropertyValue(SIDEBAR_WIDTH_CSS_VAR)).toBe('340px');

    fireEvent.doubleClick(handle);
    expect(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY)).toBeNull();
    expect(handle).toHaveAttribute('aria-valuenow', String(SIDEBAR_WIDTH_DEFAULT));
    expect(document.documentElement.style.getPropertyValue(SIDEBAR_WIDTH_CSS_VAR)).toBe('');
  });

  it('does not show the resize handle in the mobile drawer', () => {
    renderWithProviders(<AppSidebar workspaceId="ws" mode="drawer" />);
    expect(screen.queryByTestId('sidebar-resize-handle')).not.toBeInTheDocument();
  });
});
