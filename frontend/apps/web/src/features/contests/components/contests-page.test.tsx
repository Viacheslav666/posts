import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CONTEST_IDS, resetContestStore } from '@/mocks/contest-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { CONTEST_SUBTITLE } from '../model/catalog';
import { ContestsPage } from './contests-page';

const routerReplace = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: routerReplace, prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/contests`,
  useSearchParams: () => new URLSearchParams(),
}));

describe('ContestsPage', () => {
  beforeEach(() => {
    resetContestStore();
    setAccessToken('msw.access.token');
    routerReplace.mockReset();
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
    expect(CONTEST_SUBTITLE).not.toContain('—');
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
    expect(routerReplace).toHaveBeenCalledWith(`/app/${PERSONAL_WORKSPACE_ID}/contests?tab=mine`, {
      scroll: false,
    });
    expect(await screen.findByTestId(`contest-card-${CONTEST_IDS.roulette}`)).toBeInTheDocument();
    expect(screen.getByTestId(`contest-stat-participants-${CONTEST_IDS.roulette}`)).toHaveTextContent('1');
    expect(screen.getByTestId(`contest-winners-${CONTEST_IDS.roulette}`)).toBeInTheDocument();
  });

  it('searches communities when connecting a contest', async () => {
    const user = userEvent.setup();
    renderWithProviders(<ContestsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await screen.findByTestId('contests-page');
    await user.click(screen.getByTestId('contest-connect-roulette'));
    expect(await screen.findByTestId('contest-connect-channel')).toBeInTheDocument();
    await user.type(screen.getByTestId('contest-connect-channel-search'), 'новости');
    expect(screen.getByTestId('contest-connect-channel')).toHaveTextContent('Posts — новости');
  });

  it('asks for confirmation before deleting a contest', async () => {
    const user = userEvent.setup();
    renderWithProviders(<ContestsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('contests-page')).toBeInTheDocument();
    });

    await user.click(screen.getByTestId('contests-tab-mine'));
    expect(await screen.findByTestId(`contest-card-${CONTEST_IDS.roulette}`)).toBeInTheDocument();

    await user.click(screen.getByTestId(`contest-delete-${CONTEST_IDS.roulette}`));
    expect(await screen.findByTestId('contest-delete-dialog')).toBeInTheDocument();
    expect(screen.getByTestId(`contest-card-${CONTEST_IDS.roulette}`)).toBeInTheDocument();

    await user.click(screen.getByTestId('contest-delete-confirm'));
    await waitFor(() => {
      expect(screen.queryByTestId(`contest-card-${CONTEST_IDS.roulette}`)).not.toBeInTheDocument();
    });
  });
});
