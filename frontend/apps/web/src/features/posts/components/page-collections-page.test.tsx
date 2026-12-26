import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import type { PermissionAction } from '@/shared/lib/permissions';
import { renderWithProviders } from '@/test/render';

const canMap: Partial<Record<PermissionAction, boolean>> = {};

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: PermissionAction) => canMap[action] ?? false,
  useWorkspaceRole: () => 'owner',
}));

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/posts/collections`,
}));

import { PageCollectionsPage } from './page-collections-page';

describe('PageCollectionsPage', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    for (const key of Object.keys(canMap)) {
      delete canMap[key as PermissionAction];
    }
    canMap['channel_sets.view'] = true;
    canMap['channel_sets.manage'] = true;
    canMap['posts.schedule'] = true;
    canMap['channels.view'] = true;
  });

  it('renders collections from the shared channel sets API', async () => {
    renderWithProviders(<PageCollectionsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('page-collections-page')).toBeInTheDocument();
    });
    expect(screen.getByRole('heading', { name: /Наборы страниц/ })).toBeInTheDocument();
    expect(screen.getByText('В данном разделе вы можете создавать наборы из страниц.')).toBeInTheDocument();
    expect(await screen.findByText('Утренние посты')).toBeInTheDocument();
    expect(screen.getByText('2 страницы')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Пакетная загрузка картинок' })).toHaveAttribute(
      'href',
      `/app/${PERSONAL_WORKSPACE_ID}/posts/batch/images`,
    );
    expect(screen.getByRole('link', { name: 'Пакетная загрузка клипов' })).toHaveAttribute(
      'href',
      `/app/${PERSONAL_WORKSPACE_ID}/clips/batch`,
    );
  });

  it('opens the editor with community search', async () => {
    const user = userEvent.setup();
    renderWithProviders(<PageCollectionsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByText('Утренние посты');
    await user.click(screen.getByTestId('page-collection-create'));
    expect(await screen.findByTestId('page-collection-editor')).toBeInTheDocument();
    await user.type(screen.getByTestId('page-collection-search'), 'Личная');
    expect(screen.getAllByText('Личная страница').length).toBeGreaterThan(0);
    expect(screen.getByText('Моя страница VK')).toBeInTheDocument();
    expect(screen.getByText('Никита Галкин')).toBeInTheDocument();
  });
});
