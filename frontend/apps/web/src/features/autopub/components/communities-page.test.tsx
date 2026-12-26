import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAutopubStore } from '@/mocks/autopub-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { AutopubCommunitiesPage } from './communities-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/autopub/communities`,
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: () => true,
}));

describe('AutopubCommunitiesPage', () => {
  beforeEach(() => {
    resetAutopubStore();
    setAccessToken('msw.access.token');
  });

  it('lists connected rules with actions', async () => {
    renderWithProviders(<AutopubCommunitiesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await waitFor(() => {
      expect(screen.getByTestId('autopub-rules-table')).toBeInTheDocument();
    });
    expect(screen.getAllByText('Факты').length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: 'Запустить сейчас' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Редактировать' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Удалить' })).toBeInTheDocument();
  });

  it('filters connected rules by community search', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AutopubCommunitiesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('autopub-community-filter');
    await user.type(screen.getByTestId('autopub-community-filter-search'), 'новости');
    expect(screen.getByTestId('autopub-community-filter')).toHaveTextContent('Posts — новости');
    expect(screen.queryByText('VK без stories')).not.toBeInTheDocument();
  });
});
