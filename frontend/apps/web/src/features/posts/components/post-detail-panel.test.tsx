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

  it('updates ORD creative from the post actions menu', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.failed} />,
    );

    await user.click(await screen.findByTestId('post-actions-toggle'));
    expect(screen.getByRole('menuitem', { name: 'Обновить креатив в ОРД' })).toBeInTheDocument();
    await user.click(screen.getByTestId('post-ord-update-creative'));
    await waitFor(() => {
      expect(screen.getByText('Креатив обновлён в ОРД')).toBeInTheDocument();
    });
  });

  it('shows the ORD error when creative update is rejected', async () => {
    const { failNextCreativeUpdate } = await import('@/mocks/ord-store');
    failNextCreativeUpdate('VK ORD HTTP 400: {"error":"creative text is invalid"}');
    const user = userEvent.setup();
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.failed} />,
    );

    await user.click(await screen.findByTestId('post-actions-toggle'));
    await user.click(screen.getByTestId('post-ord-update-creative'));
    await waitFor(() => {
      expect(screen.getByText('Не удалось обновить креатив в ОРД')).toBeInTheDocument();
    });
    expect(screen.getByText('VK ORD HTTP 400: {"error":"creative text is invalid"}')).toBeInTheDocument();
  });

  it('hides scheduled actions for a published post', async () => {
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.published} />,
    );

    expect(await screen.findByTestId('post-detail-panel')).toBeInTheDocument();
    expect(screen.queryByTestId('scheduled-post-actions')).not.toBeInTheDocument();
  });

  it('renders attached photos, videos, and external media below the text', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostDetailPanel workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.morning} />,
    );

    const text = await screen.findByText('Доброе утро! Новости бренда за сутки.');
    const media = await screen.findByTestId('post-detail-media');
    const actions = await screen.findByTestId('scheduled-post-actions');
    expect(text.compareDocumentPosition(media) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(media.compareDocumentPosition(actions) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    const photos = await screen.findAllByTestId('post-detail-photo');
    expect(photos.length).toBeGreaterThanOrEqual(2);
    expect(await screen.findAllByTestId('media-playback')).toHaveLength(2);
    expect(screen.getByText('https://cdn.example.com/digest-clip.mp4')).toBeInTheDocument();
    expect(screen.getByText('photo-1_2')).toBeInTheDocument();

    await user.click(photos[0]!);
    expect(await screen.findByTestId('post-detail-photo-lightbox')).toBeInTheDocument();
  });
});
