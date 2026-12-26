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

import { communityHref, PostsListPage } from './posts-list-page';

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
    const singleLink = within(singleCommunity).getByRole('link', { name: 'Posts — новости' });
    expect(singleLink).toHaveAttribute('href', 'https://vk.com/posts_news');
    expect(singleLink).toHaveAttribute('target', '_blank');
    expect(singleLink).toHaveAttribute('rel', 'noopener noreferrer');
    expect(singleLink).toHaveClass('text-primary');

    const multiRow = screen.getByText('Утренний дайджест').closest('[data-testid="posts-row"]');
    expect(multiRow).not.toBeNull();
    const multiCommunity = within(multiRow as HTMLElement).getByTestId('posts-row-community');
    expect(multiCommunity).toHaveTextContent('Posts — новости +1');
    expect(multiCommunity).toHaveAttribute('title', 'Posts — новости, @posts_news');
    expect(within(multiCommunity).getByRole('link', { name: 'Posts — новости' })).toHaveAttribute(
      'href',
      'https://vk.com/posts_news',
    );

    const header = screen.getByTestId('posts-list-header');
    const row = singleRow as HTMLElement;
    expect(header.className).toContain(
      'sm:grid-cols-[1.25rem_minmax(0,1fr)_12rem_minmax(0,1fr)_9.5rem]',
    );
    expect(row.className).toContain(
      'sm:grid-cols-[1.25rem_minmax(0,1fr)_12rem_minmax(0,1fr)_9.5rem]',
    );
    expect(screen.getByTestId('posts-community-header').className).toContain('text-center');
    expect(singleCommunity.className).toContain('justify-center');
  });

  it('builds VK community URLs from screen name, group id, and profile id', () => {
    expect(communityHref({ network: 'vk', type: 'group', username: 'posts_news', externalId: '-501' })).toBe(
      'https://vk.com/posts_news',
    );
    expect(communityHref({ network: 'vk', type: 'group', externalId: '-502' })).toBe(
      'https://vk.com/club502',
    );
    expect(communityHref({ network: 'vk', type: 'profile', externalId: '123456' })).toBe(
      'https://vk.com/id123456',
    );
    expect(communityHref({ network: 'vk', url: 'https://vk.com/club9', externalId: '-9' })).toBe(
      'https://vk.com/club9',
    );
  });
});
