import { screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

let search = '';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/stories`,
  useSearchParams: () => new URLSearchParams(search),
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: () => true,
}));

import { StoriesListPage } from './stories-list-page';

describe('StoriesListPage', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    search = '';
  });

  it('switches the stories filter when the status query changes', async () => {
    const { rerender } = renderWithProviders(<StoriesListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('stories-list-page')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByTestId('stories-filter-status')).toHaveValue('all');
    });

    search = 'status=draft';
    rerender(<StoriesListPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('stories-filter-status')).toHaveValue('draft');
    });
  });
});
