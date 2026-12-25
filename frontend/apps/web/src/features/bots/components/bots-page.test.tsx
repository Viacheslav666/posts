import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { BOT_CONFIG_IDS, resetBotsStore } from '@/mocks/bots-store';
import { CHANNEL_IDS } from '@/mocks/channel-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { BotsPage } from './bots-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/bots`,
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: () => true,
}));

describe('BotsPage', () => {
  beforeEach(() => {
    resetBotsStore();
    setAccessToken('msw.access.token');
  });

  it('lists all 11 bot types and the add community action', async () => {
    renderWithProviders(<BotsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('bots-page')).toBeInTheDocument();
    expect(await screen.findByTestId('bots-type-first_comment')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-vk_stories')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-ai_assistant')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-commentator')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-chatbot')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-anon_chat')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-wikipedia')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-weather_bot')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-voice_bot')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-fact_bot')).toBeInTheDocument();
    expect(screen.getByTestId('bots-type-meme_bot')).toBeInTheDocument();
    expect(screen.getByTestId('bots-add-community')).toBeInTheDocument();
    expect(screen.getAllByText('кнопки').length).toBeGreaterThan(0);
  });

  it('connects a community and shows it in the connected tab', async () => {
    const user = userEvent.setup();
    renderWithProviders(<BotsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await screen.findByTestId('bots-channel-select');
    await user.selectOptions(screen.getByTestId('bots-channel-select'), CHANNEL_IDS.vkNews);
    await user.click(screen.getByTestId('bots-type-wikipedia'));
    await user.click(screen.getByTestId('bots-add-community'));

    await waitFor(() => {
      expect(screen.getByTestId('bots-connected-list')).toBeInTheDocument();
    });
    expect(screen.getByText('Wikipedia Бот')).toBeInTheDocument();
  });

  it('toggles, previews and opens logs for a connected bot', async () => {
    const user = userEvent.setup();
    renderWithProviders(<BotsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('bots-tab-connected'));
    expect(await screen.findByTestId(`bots-config-${BOT_CONFIG_IDS.firstComment}`)).toBeInTheDocument();

    await user.click(screen.getByTestId(`bots-preview-${BOT_CONFIG_IDS.firstComment}`));
    expect(screen.getByTestId(`bots-preview-text-${BOT_CONFIG_IDS.firstComment}`)).toHaveTextContent(
      'Спасибо, что вы с нами!',
    );

    await user.click(screen.getByTestId(`bots-logs-${BOT_CONFIG_IDS.firstComment}`));
    expect(await screen.findByTestId(`bots-log-list-${BOT_CONFIG_IDS.firstComment}`)).toHaveTextContent(
      'wall_post_new',
    );

    await user.click(screen.getByTestId(`bots-toggle-${BOT_CONFIG_IDS.firstComment}`));
    await waitFor(() => {
      expect(screen.getByTestId(`bots-config-${BOT_CONFIG_IDS.firstComment}`)).toHaveTextContent('Выключен');
    });
  });

  it('edits per-type settings and does not write unused text fields', async () => {
    const user = userEvent.setup();
    renderWithProviders(<BotsPage workspaceId={PERSONAL_WORKSPACE_ID} />);

    await user.click(await screen.findByTestId('bots-tab-connected'));
    await user.click(await screen.findByTestId(`bots-edit-${BOT_CONFIG_IDS.commentator}`));
    expect(screen.getByTestId(`bots-settings-rules-${BOT_CONFIG_IDS.commentator}`)).toBeInTheDocument();
    expect(screen.queryByTestId(`bots-settings-text-${BOT_CONFIG_IDS.commentator}`)).not.toBeInTheDocument();

    await user.clear(screen.getByTestId(`bots-settings-rules-${BOT_CONFIG_IDS.commentator}`));
    await user.type(
      screen.getByTestId(`bots-settings-rules-${BOT_CONFIG_IDS.commentator}`),
      'доставка | Доставка по городу',
    );
    await user.click(screen.getByTestId(`bots-settings-save-${BOT_CONFIG_IDS.commentator}`));
    await waitFor(() => {
      expect(screen.queryByTestId(`bots-settings-${BOT_CONFIG_IDS.commentator}`)).not.toBeInTheDocument();
    });

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.commentator}`));
    expect(screen.getByTestId(`bots-settings-rules-${BOT_CONFIG_IDS.commentator}`)).toHaveValue(
      'доставка | Доставка по городу',
    );

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.chatbot}`));
    expect(screen.getByTestId(`bots-settings-commands-${BOT_CONFIG_IDS.chatbot}`)).toBeInTheDocument();
    expect(screen.getByTestId(`bots-settings-buttons-${BOT_CONFIG_IDS.chatbot}`)).toBeInTheDocument();

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.weather}`));
    expect(screen.getByTestId(`bots-settings-city-${BOT_CONFIG_IDS.weather}`)).toHaveValue('Москва');

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.meme}`));
    expect(screen.getByTestId(`bots-settings-donors-${BOT_CONFIG_IDS.meme}`)).toHaveValue('123');

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.voice}`));
    expect(screen.getByTestId(`bots-settings-tts-${BOT_CONFIG_IDS.voice}`)).toHaveValue('free');

    await user.click(screen.getByTestId(`bots-edit-${BOT_CONFIG_IDS.ai}`));
    expect(screen.getByTestId(`bots-settings-provider-${BOT_CONFIG_IDS.ai}`)).toHaveValue('openai');
    expect(screen.getByTestId(`bots-settings-model-${BOT_CONFIG_IDS.ai}`)).toHaveValue('gpt-4o-mini');
    expect(screen.getByTestId(`bots-settings-apikey-${BOT_CONFIG_IDS.ai}`)).toBeInTheDocument();
    expect(screen.getByTestId(`bots-settings-token-${BOT_CONFIG_IDS.ai}`)).toBeInTheDocument();
  });
});
