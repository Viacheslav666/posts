import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetVkToolsStore } from '@/mocks/vk-tools-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { DeleteToolPage } from './delete-tool-page';
import { ResolveIdPage } from './resolve-id-page';
import { ToolsHubPage } from './tools-hub-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/tools`,
}));

describe('VK tools pages', () => {
  beforeEach(() => {
    resetVkToolsStore();
    setAccessToken('msw.access.token');
  });

  it('lists useful tools on the hub', async () => {
    renderWithProviders(<ToolsHubPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('tools-hub-page')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-resolve-id')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-wall-delete')).toBeInTheDocument();
    expect(screen.getByText('Полезные инструменты')).toBeInTheDocument();
  });

  it('resolves a VK screen name to a numeric id', async () => {
    const user = userEvent.setup();
    renderWithProviders(<ResolveIdPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await user.type(await screen.findByTestId('tools-resolve-input'), 'https://vk.com/durov');
    await user.click(screen.getByTestId('tools-resolve-submit'));
    expect(await screen.findByTestId('tools-resolve-result')).toBeInTheDocument();
    expect(screen.getByTestId('tools-resolve-id')).toHaveTextContent('ID:');
  });

  it('requires preview and confirmation before wall delete', async () => {
    const user = userEvent.setup();
    renderWithProviders(<DeleteToolPage workspaceId={PERSONAL_WORKSPACE_ID} kind="wall" />);
    await waitFor(() => {
      expect(screen.getByTestId('tools-channel-select')).toBeInTheDocument();
    });
    expect(screen.getByTestId('tools-start-delete')).toBeDisabled();
    await user.click(screen.getByTestId('tools-preview'));
    expect(await screen.findByTestId('tools-preview-result')).toHaveTextContent('Найдено: 3');
    await user.click(screen.getByTestId('tools-start-delete'));
    expect(screen.getByText('Будет удалено объектов: 3. Действие необратимо.')).toBeInTheDocument();
    await user.click(screen.getByTestId('tools-confirm-delete'));
    expect(await screen.findByTestId('tools-job-card')).toBeInTheDocument();
  });
});
