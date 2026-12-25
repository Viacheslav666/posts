import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CONTEST_IDS, resetContestStore } from '@/mocks/contest-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { CONTEST_SUBTITLE } from '../model/catalog';
import { ContestsPage } from './contests-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/contests`,
  useSearchParams: () => new URLSearchParams(),
}));

describe('ContestsPage', () => {
  beforeEach(() => {
    resetContestStore();
    setAccessToken('msw.access.token');
  });

  it('shows catalog banners, ten mechanics and theme presets', async () => {
    renderWithProviders(<ContestsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('contests-page')).toBeInTheDocument();
    });

    expect(screen.getByText(CONTEST_SUBTITLE)).toBeInTheDocument();
    expect(screen.getByTestId('contest-banner-winter_roulette')).toBeInTheDocument();
    expect(screen.getByTestId('contest-mechanic-roulette')).toBeInTheDocument();
    expect(screen.getByTestId('contest-mechanic-winner_picker')).toBeInTheDocument();
    expect(screen.getByTestId('contest-theme-shooting_range')).toBeInTheDocument();
    expect(screen.getByTestId('contest-theme-may_roulette')).toBeInTheDocument();
    expect(screen.queryByText(/—/)).not.toBeInTheDocument();
  });

  it('opens an example and lists my contests with stats', async () => {
    const user = userEvent.setup();
    renderWithProviders(<ContestsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('contests-page')).toBeInTheDocument();
    });

    await user.click(screen.getByTestId('contest-example-safe'));
    expect(await screen.findByText(/Верный код открывает сейф/)).toBeInTheDocument();
    await user.keyboard('{Escape}');

    await user.click(screen.getByTestId('contests-tab-mine'));
    expect(await screen.findByTestId(`contest-card-${CONTEST_IDS.roulette}`)).toBeInTheDocument();
    expect(screen.getByTestId(`contest-stat-participants-${CONTEST_IDS.roulette}`)).toHaveTextContent('1');
    expect(screen.getByTestId(`contest-winners-${CONTEST_IDS.roulette}`)).toBeInTheDocument();
  });
});
