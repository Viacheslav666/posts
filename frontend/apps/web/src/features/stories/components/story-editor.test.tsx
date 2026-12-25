import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { StoryEditor } from './story-editor';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
}));

describe('StoryEditor', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
  });

  it('opens story creation with zero communities and community search copy', async () => {
    renderWithProviders(<StoryEditor workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByRole('heading', { name: 'Создать историю' })).toBeInTheDocument();
    expect(screen.getByTestId('story-editor-columns')).toHaveClass('lg:grid-cols-12');
    expect(screen.getByTestId('story-main-column')).toBeInTheDocument();
    expect(screen.getByTestId('story-side-column')).toBeInTheDocument();
    expect(screen.getByLabelText('Сообщества')).toBeInTheDocument();
    expect(screen.getByPlaceholderText('Поиск сообществ')).toBeInTheDocument();
    expect(screen.queryByPlaceholderText('Поиск канала')).not.toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText('Выбрано: 0')).toBeInTheDocument();
    });
    const picker = screen.getByTestId('story-channel-picker');
    const boxes = picker.querySelectorAll('input[type="checkbox"]');
    expect([...boxes].some((box) => (box as HTMLInputElement).checked)).toBe(false);

    expect(screen.queryByTestId('story-preview')).not.toBeInTheDocument();
    await userEvent.click(screen.getByTestId('story-preview-toggle'));
    expect(screen.getByTestId('story-preview')).toBeInTheDocument();
  });
});
