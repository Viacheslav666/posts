import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { archiveRule, ITEM_IDS, resetGrabberStore, RULE_IDS } from '@/mocks/grabber-store';
import {
  clearProjects,
  PERSONAL_WORKSPACE_ID,
  resetWorkspaceStore,
} from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { GrabberArchivePage } from './grabber-archive-page';
import { GrabberPage } from './grabber-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/automations/grabber`,
}));

describe('GrabberPage (FE-14 / TC-GRAB)', () => {
  beforeEach(() => {
    resetGrabberStore();
    resetWorkspaceStore();
    setAccessToken('msw.access.token');
  });

  it('shows KPI cards, create form and active communities', async () => {
    renderWithProviders(<GrabberPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await waitFor(() => {
      expect(screen.getByTestId('grabber-kpi')).toBeInTheDocument();
    });
    expect(screen.getByTestId('grabber-kpi-limit')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-kpi-count')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-kpi-balance')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-kpi-interval')).toHaveTextContent('минут');
    expect(screen.getByTestId('grabber-create-panel')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-show-full-settings')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-search')).toBeInTheDocument();
  });

  it('opens moderation queue from the queue tab (TC-GRAB-08/09)', async () => {
    const user = userEvent.setup();
    renderWithProviders(<GrabberPage workspaceId={PERSONAL_WORKSPACE_ID} initialTab="queue" />);

    await waitFor(() => {
      expect(screen.getByTestId('grabber-moderation-queue')).toBeInTheDocument();
    });

    const approve = await screen.findByTestId(`grabber-approve-${ITEM_IDS.pending1}`);
    await user.click(approve);

    await waitFor(() => {
      expect(screen.queryByTestId(`grabber-approve-${ITEM_IDS.pending1}`)).not.toBeInTheDocument();
    });
  });

  it('renders the create form when the workspace starts with zero projects', async () => {
    resetWorkspaceStore();
    clearProjects(PERSONAL_WORKSPACE_ID);
    renderWithProviders(<GrabberPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('grabber-rule-form')).toBeInTheDocument();
    expect(screen.queryByText('Создание граббера сейчас недоступно.')).not.toBeInTheDocument();
  });

  it('lists active/paused rules with edit and hides archived (TC-GRAB-01)', async () => {
    archiveRule(RULE_IDS.rssModerate);
    renderWithProviders(<GrabberPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    const list = await screen.findByTestId('grabber-rules-list');
    expect(within(list).getByTestId(`grabber-rule-${RULE_IDS.vkActive}`)).toBeInTheDocument();
    expect(within(list).getByTestId(`grabber-rule-${RULE_IDS.vkRateLimited}`)).toBeInTheDocument();
    expect(within(list).queryByTestId(`grabber-rule-${RULE_IDS.rssModerate}`)).not.toBeInTheDocument();
    expect(within(list).getByTestId(`grabber-edit-${RULE_IDS.vkActive}`)).toHaveTextContent('Редактировать');
    expect(within(list).getByTestId(`grabber-run-${RULE_IDS.vkActive}`)).toHaveTextContent(
      'Проверить записи вручную',
    );
    expect(
      within(list).getByTestId(`grabber-rate-limit-pause-${RULE_IDS.vkRateLimited}`),
    ).toHaveTextContent('Приостановлено из-за ошибки VK API #29 «Rate limit reached» до ');
    expect(
      within(list).getByTestId(`grabber-rate-limit-resume-${RULE_IDS.vkRateLimited}`),
    ).toHaveTextContent('Возобновить сейчас');
  });
});

describe('GrabberArchivePage', () => {
  beforeEach(() => {
    resetGrabberStore();
    setAccessToken('msw.access.token');
  });

  it('lists archived grabbers with restore', async () => {
    archiveRule(RULE_IDS.rssModerate);
    renderWithProviders(<GrabberArchivePage workspaceId={PERSONAL_WORKSPACE_ID} />);

    const list = await screen.findByTestId('grabber-archive-list');
    expect(within(list).getByTestId(`grabber-rule-${RULE_IDS.rssModerate}`)).toBeInTheDocument();
    expect(within(list).getByTestId(`grabber-restore-${RULE_IDS.rssModerate}`)).toHaveTextContent(
      'Восстановить',
    );
    expect(within(list).getByTestId(`grabber-delete-${RULE_IDS.rssModerate}`)).toHaveTextContent('Удалить');
  });
});
