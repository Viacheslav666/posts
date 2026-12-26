import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { POST_IDS, resetPostStore } from '@/mocks/post-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import type { PermissionAction } from '@/shared/lib/permissions';
import { renderWithProviders } from '@/test/render';

const canMap: Partial<Record<PermissionAction, boolean>> = {};
const routerPush = vi.fn();

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: PermissionAction) => canMap[action] ?? false,
  useWorkspaceRole: () => 'owner',
}));

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: routerPush, replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('next/dynamic', async () => {
  const { CalendarBoard } = await import('./calendar-board');
  return {
    default: () => CalendarBoard,
  };
});

import { CalendarPage } from './calendar-page';

function mockMatchMedia() {
  window.matchMedia = vi.fn().mockImplementation((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    addListener: vi.fn(),
    removeListener: vi.fn(),
    dispatchEvent: vi.fn(),
  }));
}

async function renderCalendar() {
  renderWithProviders(<CalendarPage workspaceId={PERSONAL_WORKSPACE_ID} />);
  await screen.findByTestId('calendar-board');
}

async function ensureStoryVisible(user: ReturnType<typeof userEvent.setup>) {
  if (!screen.queryByText('Вечерняя история VK')) {
    await user.click(screen.getByRole('button', { name: 'Вперёд' }));
  }
  return screen.findByText('Вечерняя история VK');
}

describe('CalendarPage stories', () => {
  beforeEach(() => {
    resetPostStore();
    setAccessToken('msw.access.token');
    routerPush.mockReset();
    mockMatchMedia();
    for (const key of Object.keys(canMap)) {
      delete canMap[key as PermissionAction];
    }
    canMap['calendar.view'] = true;
    canMap['calendar.move'] = true;
  });

  it('shows scheduled stories next to posts with a distinct marker', async () => {
    const user = userEvent.setup();
    await renderCalendar();
    const storyTitle = await ensureStoryVisible(user);
    const storyCard = storyTitle.closest('[data-testid="calendar-event"]');
    expect(storyCard).toHaveAttribute('data-content-kind', 'story');
    expect(within(storyCard as HTMLElement).getByTestId('calendar-story-badge')).toHaveTextContent('История');
    expect(within(storyCard as HTMLElement).getByTestId('calendar-story-icon')).toBeInTheDocument();

    const postCard = screen.getAllByTestId('calendar-event').find((node) => node.getAttribute('data-content-kind') === 'post');
    expect(postCard).toBeTruthy();
    expect(within(postCard as HTMLElement).getByTestId('calendar-post-icon')).toBeInTheDocument();
    expect(within(postCard as HTMLElement).queryByTestId('calendar-story-badge')).not.toBeInTheDocument();
    expect(screen.getByTestId('calendar-legend')).toHaveTextContent('Посты');
    expect(screen.getByTestId('calendar-legend')).toHaveTextContent('Истории');
  });

  it('filters the board to stories or posts', async () => {
    const user = userEvent.setup();
    await renderCalendar();
    await ensureStoryVisible(user);

    await user.click(screen.getByRole('tab', { name: 'Истории' }));
    await waitFor(() => {
      expect(screen.getByText('Вечерняя история VK')).toBeInTheDocument();
      expect(screen.queryByText('Утренний дайджест')).not.toBeInTheDocument();
    });
    expect(screen.getAllByTestId('calendar-event').every((node) => node.getAttribute('data-content-kind') === 'story')).toBe(
      true,
    );

    await user.click(screen.getByRole('tab', { name: 'Посты' }));
    await waitFor(() => {
      expect(screen.queryByText('Вечерняя история VK')).not.toBeInTheDocument();
    });
    expect(screen.getAllByTestId('calendar-event').every((node) => node.getAttribute('data-content-kind') === 'post')).toBe(
      true,
    );
  });

  it('opens day details with the same story and post markers', async () => {
    const user = userEvent.setup();
    await renderCalendar();
    const storyTitle = await ensureStoryVisible(user);
    const cell = storyTitle.closest('[data-day]');
    expect(cell).toBeTruthy();
    await user.click(within(cell as HTMLElement).getByTestId('calendar-day-open'));

    const dialog = await screen.findByTestId('calendar-day-details');
    expect(within(dialog).getByText('Вечерняя история VK')).toBeInTheDocument();
    expect(within(dialog).getByTestId('calendar-story-badge')).toHaveTextContent('История');
    expect(within(dialog).getByTestId('calendar-story-icon')).toBeInTheDocument();

    await user.click(within(dialog).getByText('Вечерняя история VK'));
    expect(routerPush).toHaveBeenCalledWith(`/app/${PERSONAL_WORKSPACE_ID}/posts/${POST_IDS.storyVk}`);
  });
});
