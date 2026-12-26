import { screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

let search = '';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/posts`,
  useSearchParams: () => new URLSearchParams(search),
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: () => true,
}));

vi.mock('@/shared/ws/use-publication-updates', () => ({
  usePublicationUpdates: () => 'idle',
}));

vi.mock('@tanstack/react-virtual', () => ({
  useVirtualizer: ({ count }: { count: number }) => ({
    getTotalSize: () => count * 64,
    getVirtualItems: () =>
      Array.from({ length: count }, (_, index) => ({
        index,
        start: index * 64,
        size: 64,
        key: index,
      })),
  }),
}));

import { PostsListPage } from './posts-list-page';

describe('PostsListPage', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    search = '';
  });

  it('applies the status query from the sidebar and updates when it changes', async () => {
    const { rerender } = renderWithProviders(<PostsListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('posts-list-page')).toBeInTheDocument();
    expect(screen.getByTestId('posts-filter-status')).toHaveTextContent('Все статусы');

    search = 'status=draft';
    rerender(<PostsListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('posts-filter-status')).toHaveTextContent('Черновик');
    });

    search = 'status=published';
    rerender(<PostsListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('posts-filter-status')).toHaveTextContent('Опубликован');
    });

    search = 'status=scheduled';
    rerender(<PostsListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('posts-filter-status')).toHaveTextContent('Запланирован');
    });
  });

  it('shows the target community column for single and multi-channel posts', async () => {
    renderWithProviders(<PostsListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('posts-community-header')).toHaveTextContent('Сообщество');
    expect(await screen.findByText('Акция недели')).toBeInTheDocument();

    const singleRow = screen.getByText('Акция недели').closest('[data-testid="posts-row"]');
    expect(singleRow).not.toBeNull();
    const singleCommunity = within(singleRow as HTMLElement).getByTestId('posts-row-community');
    expect(singleCommunity).toHaveTextContent('Posts — новости');
    expect(singleCommunity).toHaveAttribute('title', 'Posts — новости');
    expect(singleCommunity).not.toHaveTextContent('+');

    const multiRow = screen.getByText('Утренний дайджест').closest('[data-testid="posts-row"]');
    expect(multiRow).not.toBeNull();
    const multiCommunity = within(multiRow as HTMLElement).getByTestId('posts-row-community');
    expect(multiCommunity).toHaveTextContent('Posts — новости +1');
    expect(multiCommunity).toHaveAttribute('title', 'Posts — новости, @posts_news');
  });
});
