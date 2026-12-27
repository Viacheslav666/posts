import { screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CHANNEL_IDS } from '@/mocks/channel-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import type { PermissionAction } from '@/shared/lib/permissions';
import { renderWithProviders } from '@/test/render';

const canMap: Partial<Record<PermissionAction, boolean>> = {};

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: PermissionAction) => canMap[action] ?? false,
  useWorkspaceRole: () => 'owner',
}));

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/channels`,
  useSearchParams: () => new URLSearchParams(),
}));

import { ChannelsPage } from './channels-page';

describe('ChannelsPage', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    for (const key of Object.keys(canMap)) {
      delete canMap[key as PermissionAction];
    }
  });

  it('renders network grids and status badges for owner', async () => {
    canMap['channels.view'] = true;
    canMap['channels.manage'] = true;
    canMap['channel_sets.view'] = true;
    canMap['channel_sets.manage'] = true;

    renderWithProviders(<ChannelsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('channels-page')).toBeInTheDocument();
    });

    expect(screen.getByRole('heading', { name: 'Группы' })).toBeInTheDocument();
    expect(screen.getByTestId('channels-summary-total')).toBeInTheDocument();
    expect(screen.getByText('Всего групп')).toBeInTheDocument();
    expect(screen.getByText('Подключённые')).toBeInTheDocument();
    expect(Number(screen.getByTestId('channels-summary-total').textContent)).toBeGreaterThan(0);
    expect(Number(screen.getByTestId('channels-summary-connected').textContent)).toBeGreaterThan(0);
    expect(await screen.findByTestId('vk-connection-panel')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Подключение ВКонтакте' })).toBeInTheDocument();
    expect(screen.getByTestId('plan-limit-banner')).toBeInTheDocument();
    expect(screen.getAllByText('Активен').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Переподключить').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Нет прав').length).toBeGreaterThan(0);
    expect(screen.getByTestId('vk-personal-pages')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /Личные страницы/ })).toBeInTheDocument();
    expect(screen.getByText('Никита Галкин')).toBeInTheDocument();
    expect(screen.getByText('Моя страница VK')).toBeInTheDocument();
    expect(screen.getAllByText('Личная страница').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Группа').length).toBeGreaterThan(0);
    expect(screen.getByText('Публикация недоступна')).toBeInTheDocument();
    expect(
      screen.getByText(
        'Это личная страница ВКонтакте. Через VK ID публикация на её стену недоступна. Сообщества работают отдельно. Если страница не нужна, отключите её.',
      ),
    ).toBeInTheDocument();
    expect(
      screen.queryByText('VK не разрешает публикацию с этим типом подключения. Переподключите канал.'),
    ).not.toBeInTheDocument();
    const personalCard = screen.getByTestId(`channel-card-${CHANNEL_IDS.vkWallBlocked}`);
    expect(personalCard).toHaveAttribute('data-channel-kind', 'personal-page');
    expect(personalCard).not.toHaveTextContent('Нет прав');
    expect(screen.queryByTestId(`reconnect-${CHANNEL_IDS.vkWallBlocked}`)).not.toBeInTheDocument();
    expect(screen.getByTestId(`disconnect-${CHANNEL_IDS.vkWallBlocked}`)).toBeInTheDocument();
    expect(screen.getByTestId(`reconnect-${CHANNEL_IDS.vkProfile}`)).toBeInTheDocument();
    expect(screen.getByTestId(`reconnect-${CHANNEL_IDS.vkShop}`)).toBeInTheDocument();
  });

  it('hides connect controls without channels.manage', async () => {
    canMap['channels.view'] = true;
    canMap['channels.manage'] = false;
    canMap['channel_sets.view'] = true;
    canMap['channel_sets.manage'] = false;

    renderWithProviders(<ChannelsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('channels-page')).toBeInTheDocument();
    });

    expect(screen.queryByTestId('channels-connect')).not.toBeInTheDocument();
    expect(screen.queryByTestId('connect-network-tg')).not.toBeInTheDocument();
  });

  it('shows forbidden empty state without channels.view', async () => {
    canMap['channels.view'] = false;

    renderWithProviders(<ChannelsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByText('Нет доступа')).toBeInTheDocument();
  });
});
