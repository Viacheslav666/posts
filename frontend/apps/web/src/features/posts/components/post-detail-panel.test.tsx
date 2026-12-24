import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { getPost, POST_IDS } from '@/mocks/post-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { PostDetailPanel } from './post-detail-panel';

const push = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push, replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('@/shared/ws/use-publication-updates', () => ({
  usePublicationUpdates: () => 'idle',
}));

describe('PostDetailPanel scheduled actions', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    push.mockReset();
  });

  it('shows four actions for a scheduled post', async () => {
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.morning} />,
    );

    expect(await screen.findByTestId('scheduled-post-actions')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Опубликовать сейчас' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Редактировать пост' })).toHaveAttribute(
      'href',
      `/app/${PERSONAL_WORKSPACE_ID}/posts/${POST_IDS.morning}/edit`,
    );
    expect(screen.getByRole('button', { name: 'Запланировать другое время выхода' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Удалить пост' })).toBeInTheDocument();
  });

  it('publishes a scheduled post after confirmation', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.morning} />,
    );

    await user.click(await screen.findByTestId('scheduled-publish-now'));
    expect(await screen.findByTestId('scheduled-publish-dialog')).toBeInTheDocument();
    await user.click(screen.getByTestId('scheduled-publish-confirm'));
    await waitFor(() => {
      expect(screen.getByText('Пост отправлен на публикацию')).toBeInTheDocument();
    });
    const published = getPost(POST_IDS.morning);
    const sibling = getPost(POST_IDS.weekAhead);
    expect(published?.scheduledAt).toBeTruthy();
    expect(new Date(published!.scheduledAt!).getTime()).toBeLessThan(Date.now() + 60_000);
    expect(sibling?.status).toBe('scheduled');
    expect(sibling?.scheduledAt).toBeTruthy();
    expect(new Date(sibling!.scheduledAt!).getTime()).toBeGreaterThan(Date.now() + 24 * 60 * 60 * 1000);
  });

  it('hides scheduled actions for a published post', async () => {
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.published} />,
    );

    expect(await screen.findByTestId('post-detail-panel')).toBeInTheDocument();
    expect(screen.queryByTestId('scheduled-post-actions')).not.toBeInTheDocument();
  });
});
