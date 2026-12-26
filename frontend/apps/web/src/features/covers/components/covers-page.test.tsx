import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { COVER_IDS, resetCoversStore } from '@/mocks/covers-store';
import { resetEventSubscriptionStore } from '@/mocks/event-subscription-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { CoversPage } from './covers-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/covers`,
}));

describe('CoversPage', () => {
  beforeEach(() => {
    resetCoversStore();
    resetEventSubscriptionStore();
    setAccessToken('msw.access.token');
  });

  it('lists covers and shows the 1920 canvas editor', async () => {
    renderWithProviders(<CoversPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('covers-page')).toBeInTheDocument();
    expect(await screen.findByTestId(`cover-item-${COVER_IDS.demo}`)).toBeInTheDocument();
    expect(screen.getByTestId('covers-canvas')).toBeInTheDocument();
    expect(screen.getByTestId('covers-safe-zone')).toBeInTheDocument();
    expect(screen.getByTestId('covers-add-widget')).toBeInTheDocument();
    expect(screen.getByText('Мои виджеты')).toBeInTheDocument();
    expect(screen.getByText('Готовые шаблоны')).toBeInTheDocument();
  });

  it('searches communities in the cover editor', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CoversPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('covers-community-picker');
    await user.type(screen.getByTestId('covers-community-picker-search'), 'stories');
    expect(screen.getByText('VK без stories')).toBeInTheDocument();
    expect(screen.queryByText('Posts — новости')).not.toBeInTheDocument();
  });

  it('toggles the grid and cover status', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CoversPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('covers-canvas');

    await user.click(screen.getByTestId('covers-grid-toggle'));
    expect(screen.getByTestId('covers-grid')).toBeInTheDocument();

    await user.click(screen.getByTestId('covers-status-toggle'));
    expect(screen.getByTestId('covers-status-toggle')).toBeChecked();
  });

  it('renders a live preview from the backend', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CoversPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('covers-preview');
    await user.click(screen.getByTestId('covers-preview'));
    await waitFor(() => {
      expect(screen.getByTestId('covers-preview-image')).toBeInTheDocument();
    });
  });

  it('shows calm callback status when the selected VK channel has no event subscription', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CoversPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('covers-canvas');

    await user.click(screen.getByTestId('covers-channel'));
    await user.click(await screen.findByRole('option', { name: 'VK без stories' }));

    await waitFor(() => {
      expect(screen.getByTestId('channel-event-status')).toHaveAttribute(
        'data-status',
        'not_configured',
      );
    });
    expect(screen.getByTestId('covers-callback-status')).toHaveTextContent('События не подключены');
    expect(screen.queryByTestId('channel-event-status-error')).not.toBeInTheDocument();
    expect(screen.queryByText('Не удалось загрузить статус')).not.toBeInTheDocument();
    expect(screen.queryByText('Проверьте доступ к каналу или повторите позже.')).not.toBeInTheDocument();
  });
});
