import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import {
  resetCommunityMessagesStore,
  seedCommunityMessagesStore,
} from '@/mocks/community-messages-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { CommunityMessagesPage } from './community-messages-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/messages`,
}));

describe('CommunityMessagesPage', () => {
  beforeEach(() => {
    resetCommunityMessagesStore();
    seedCommunityMessagesStore();
    setAccessToken('msw.access.token');
  });

  it('shows conversations and opens a thread', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('community-messages-page')).toBeInTheDocument();
    const list = await screen.findByTestId('community-messages-conversations');
    expect(await within(list).findByText('Анна Иванова')).toBeInTheDocument();
    expect(screen.getByTestId('community-unread-42')).toBeInTheDocument();

    await user.click(screen.getByTestId('community-conversation-42'));
    await waitFor(() => {
      expect(screen.getByTestId('community-messages-thread')).toHaveTextContent(
        'Здравствуйте, подскажите по заказу',
      );
    });
  });

  it('filters unread conversations and sends a reply', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await screen.findByTestId('community-conversation-42');
    await user.click(screen.getByTestId('community-messages-filter-unread'));
    await waitFor(() => {
      expect(screen.queryByTestId('community-conversation-43')).not.toBeInTheDocument();
    });

    await user.click(screen.getByTestId('community-conversation-42'));
    await user.type(screen.getByTestId('community-messages-reply'), 'Заказ уже в пути');
    await user.click(screen.getByTestId('community-messages-send'));
    await waitFor(() => {
      expect(screen.getByTestId('community-messages-thread')).toHaveTextContent('Заказ уже в пути');
    });
  });

  it('shows empty state when no community is connected', async () => {
    resetCommunityMessagesStore();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('community-messages-empty')).toBeInTheDocument();
    expect(screen.getByText('Сообщества ещё не подключены')).toBeInTheDocument();
  });
});
