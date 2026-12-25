import { screen, waitFor } from '@testing-library/react';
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
}));

import { BatchUploadPage } from './batch-upload-page';

describe('BatchUploadPage', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    for (const key of Object.keys(canMap)) {
      delete canMap[key as PermissionAction];
    }
    canMap['posts.bulk'] = true;
    canMap['posts.schedule'] = true;
    canMap['media.manage'] = true;
    canMap['media.view'] = true;
    canMap['channel_sets.view'] = true;
    canMap['channels.view'] = true;
  });

  it('renders image batch upload with dropzone and schedule controls', async () => {
    renderWithProviders(<BatchUploadPage workspaceId={PERSONAL_WORKSPACE_ID} kind="images" />);
    await waitFor(() => {
      expect(screen.getByTestId('batch-upload-images')).toBeInTheDocument();
    });
    expect(screen.getByRole('heading', { name: 'Пакетная загрузка картинок' })).toBeInTheDocument();
    expect(screen.getByTestId('file-dropzone')).toBeInTheDocument();
    expect(screen.getByTestId('community-set-search')).toBeInTheDocument();
    expect(screen.getByText('1 картинка = 1 пост')).toBeInTheDocument();
    expect(screen.getByTestId('batch-upload-submit')).toHaveTextContent('Запланировать посты');
  });

  it('renders clip batch upload for VK clips', async () => {
    renderWithProviders(<BatchUploadPage workspaceId={PERSONAL_WORKSPACE_ID} kind="clips" />);
    await waitFor(() => {
      expect(screen.getByTestId('batch-upload-clips')).toBeInTheDocument();
    });
    expect(screen.getByRole('heading', { name: 'Пакетная загрузка клипов' })).toBeInTheDocument();
    expect(screen.getByText('Описание и хэштеги')).toBeInTheDocument();
  });
});
