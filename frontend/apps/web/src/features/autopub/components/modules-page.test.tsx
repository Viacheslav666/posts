import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAutopubStore } from '@/mocks/autopub-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { AutopubModulesPage } from './modules-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/autopub/modules`,
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: () => true,
}));

describe('AutopubModulesPage', () => {
  beforeEach(() => {
    resetAutopubStore();
    setAccessToken('msw.access.token');
  });

  it('renders 14 module cards with connect and example actions', async () => {
    renderWithProviders(<AutopubModulesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await waitFor(() => {
      expect(screen.getByTestId('autopub-modules-grid')).toBeInTheDocument();
    });
    expect(screen.getByTestId('autopub-module-weather')).toBeInTheDocument();
    expect(screen.getByTestId('autopub-module-json')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Подключить' })).toHaveLength(14);
    expect(screen.getAllByRole('button', { name: 'Пример' })).toHaveLength(14);
  });

  it('searches communities in the connect dialog', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AutopubModulesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('autopub-module-weather');
    await user.click(screen.getAllByRole('button', { name: 'Подключить' })[0]!);
    expect(await screen.findByTestId('autopub-community-picker')).toBeInTheDocument();
    await user.type(screen.getByTestId('autopub-community-picker-search'), 'stories');
    expect(screen.getByText('VK без stories')).toBeInTheDocument();
    expect(screen.queryByText('Posts — новости')).not.toBeInTheDocument();
  });

  it('opens a realistic example post', async () => {
    const user = userEvent.setup();
    renderWithProviders(<AutopubModulesPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('autopub-module-facts');
    await user.click(screen.getAllByRole('button', { name: 'Пример' })[3]!);
    expect(await screen.findByText(/осьминога три сердца/i)).toBeInTheDocument();
  });
});
