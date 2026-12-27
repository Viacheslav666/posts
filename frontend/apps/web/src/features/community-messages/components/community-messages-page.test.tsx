import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CHANNEL_IDS } from '@/mocks/channel-store';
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
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
  });

  it('shows conversations and opens a thread', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('community-messages-page')).toBeInTheDocument();
    const list = await screen.findByTestId('community-messages-conversations');
    expect(await within(list).findByText('Анна Иванова')).toBeInTheDocument();
    expect(screen.getByTestId('community-unread-42')).toBeInTheDocument();
    const conversationButtons = within(list).getAllByRole('button');
    expect(conversationButtons[0]).toHaveAttribute('data-testid', 'community-conversation-42');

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

  it('lists workspace communities with search and starts oauth from Connect', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('community-messages-connect'));
    const dialog = await screen.findByTestId('community-messages-connect-dialog');
    expect(dialog.className).toContain('overflow-x-hidden');
    expect(await screen.findByTestId(`community-messages-connect-item-${CHANNEL_IDS.vkNews}`)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Закрыть' })).toBeInTheDocument();
    expect(screen.getByTestId(`community-messages-disconnect-${CHANNEL_IDS.vkNews}`)).toBeInTheDocument();

    await user.type(screen.getByTestId('community-messages-connect-search'), '503');
    expect(screen.getByTestId('community-messages-connect-item-019a0000-chan-7000-8000-000000000008')).toBeInTheDocument();
    expect(screen.queryByTestId(`community-messages-connect-item-${CHANNEL_IDS.vkNews}`)).not.toBeInTheDocument();

    const assign = vi.fn();
    vi.stubGlobal('location', {
      ...window.location,
      assign,
      origin: window.location.origin,
      href: window.location.href,
    });
    try {
      await user.click(screen.getByTestId('community-messages-connect-019a0000-chan-7000-8000-000000000008'));
      await waitFor(() => {
        expect(assign).toHaveBeenCalled();
      });
      expect(String(assign.mock.calls[0]?.[0])).toContain('group_ids=503');
      expect(String(assign.mock.calls[0]?.[0])).not.toContain('group_ids=501');
      expect(String(assign.mock.calls[0]?.[0])).not.toContain(',');
      expect(JSON.parse(window.sessionStorage.getItem('posts.community-messages.oauth') ?? '{}')).toMatchObject({
        vkGroupId: 503,
      });
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('disconnects messages for one community without touching the others', async () => {
    const user = userEvent.setup();
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('community-messages-connect'));
    expect(await screen.findByTestId(`community-messages-disconnect-${CHANNEL_IDS.vkNews}`)).toBeInTheDocument();
    expect(screen.getByTestId('community-messages-connect-019a0000-chan-7000-8000-000000000008')).toBeInTheDocument();

    await user.click(screen.getByTestId(`community-messages-disconnect-${CHANNEL_IDS.vkNews}`));
    await waitFor(() => {
      expect(screen.getByTestId(`community-messages-connect-${CHANNEL_IDS.vkNews}`)).toBeInTheDocument();
    });
    expect(screen.getByTestId('community-messages-connect-019a0000-chan-7000-8000-000000000008')).toBeInTheDocument();
  });

  it('starts oauth for selected unconnected communities', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('community-messages-connect'));
    expect(await screen.findByTestId('community-messages-connect-all')).toBeInTheDocument();
    await user.click(screen.getByTestId('community-messages-select-019a0000-chan-7000-8000-000000000008'));
    expect(screen.getByTestId('community-messages-connect-selected')).toHaveTextContent('Подключить выбранные (1)');

    const assign = vi.fn();
    vi.stubGlobal('location', {
      ...window.location,
      assign,
      origin: window.location.origin,
      href: window.location.href,
    });
    try {
      await user.click(screen.getByTestId('community-messages-connect-selected'));
      await waitFor(() => {
        expect(assign).toHaveBeenCalled();
      });
      expect(String(assign.mock.calls[0]?.[0])).toContain('group_ids=503');
      expect(String(assign.mock.calls[0]?.[0])).not.toContain('group_ids=501');
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('connects every unconnected community from Connect all', async () => {
    const user = userEvent.setup();
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('community-messages-connect'));
    await screen.findByTestId('community-messages-connect-all');

    const assign = vi.fn();
    vi.stubGlobal('location', {
      ...window.location,
      assign,
      origin: window.location.origin,
      href: window.location.href,
    });
    try {
      await user.click(screen.getByTestId('community-messages-connect-all'));
      await waitFor(() => {
        expect(assign).toHaveBeenCalled();
      });
      const url = String(assign.mock.calls[0]?.[0]);
      expect(url).toContain('group_ids=');
      expect(url).toContain('503');
      expect(url).not.toContain('group_ids=501');
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('shows the next batch controls after a persisted oauth queue returns', async () => {
    window.sessionStorage.setItem(
      'posts.community-messages.oauth-batch',
      JSON.stringify({
        workspaceId: PERSONAL_WORKSPACE_ID,
        targetGroupIds: [501, 503, 777],
        inFlight: true,
        awaitingContinue: false,
      }),
    );
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('community-messages-batch-progress')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByTestId('community-messages-batch-continue')).toHaveTextContent(
        'Подключить следующую партию (2)',
      );
    });
    expect(screen.getByTestId('community-messages-batch-stop')).toHaveTextContent('Остановить');
  });

  it('disconnects selected connected communities', async () => {
    const user = userEvent.setup();
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    renderWithProviders(<CommunityMessagesPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('community-messages-connect'));
    await user.click(await screen.findByTestId(`community-messages-select-${CHANNEL_IDS.vkNews}`));
    expect(screen.getByTestId('community-messages-disconnect-selected')).toHaveTextContent(
      'Отключить выбранные (1)',
    );
    await user.click(screen.getByTestId('community-messages-disconnect-selected'));
    await waitFor(() => {
      expect(screen.getByTestId(`community-messages-connect-${CHANNEL_IDS.vkNews}`)).toBeInTheDocument();
    });
  });
});
