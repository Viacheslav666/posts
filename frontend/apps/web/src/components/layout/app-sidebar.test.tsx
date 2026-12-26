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

vi.mock('next/navigation', () => ({
  usePathname: () => '/app/ws/posts',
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
  'calendar.view',
  'analytics.view',
  'ord.view',
  'ord.reports.run',
  'automations.view',
  'automations.manage',
  'notifications.manage_self',
];

describe('AppSidebar', () => {
  beforeEach(() => {
    granted.clear();
    for (const action of ALL) {
      granted.add(action);
    }
    window.localStorage.clear();
    document.documentElement.style.removeProperty(SIDEBAR_WIDTH_CSS_VAR);
  });

  it('opens one dropdown at a time and closes it on Escape', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    await user.click(screen.getByTestId('nav-chevron-posts'));
    expect(screen.getByRole('menu', { name: 'Посты' })).toBeInTheDocument();

    await user.click(screen.getByTestId('nav-chevron-stories'));
    expect(screen.queryByRole('menu', { name: 'Посты' })).not.toBeInTheDocument();
    expect(screen.getByRole('menu', { name: 'Истории' })).toBeInTheDocument();

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu', { name: 'Истории' })).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-suggest')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-create-post')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-item-communities')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-dashboard')).toBeInTheDocument();
    expect(screen.queryByTestId('nav-search')).not.toBeInTheDocument();
    expect(screen.queryByTestId('nav-quick-actions')).not.toBeInTheDocument();
    expect(screen.queryByText('Поиск')).not.toBeInTheDocument();
    expect(screen.getByTestId('nav-item-posts')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-contests')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-channels')).toBeInTheDocument();
    expect(screen.getByTestId('nav-item-covers')).toBeInTheDocument();
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-automations'));
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-tools'));
    expect(screen.getByTestId('nav-bottom')).toContainElement(screen.getByTestId('nav-item-media'));
    expect(screen.getByTestId('nav-item-tools')).toHaveTextContent('Полезные инструменты');
  });

  it('filters items and subitems the role cannot access', async () => {
    granted.delete('billing.view');
    granted.delete('posts.create');
    granted.delete('posts.schedule');
    const user = userEvent.setup();
    renderWithProviders(<AppSidebar workspaceId="ws" />);

    expect(screen.queryByTestId('nav-item-billing')).not.toBeInTheDocument();
    await user.click(screen.getByTestId('nav-chevron-posts'));
    expect(screen.queryByRole('menuitem', { name: 'Создать пост' })).not.toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: 'Черновики' })).toBeInTheDocument();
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
