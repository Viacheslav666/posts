import { screen, waitFor } from '@testing-library/react';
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
});
