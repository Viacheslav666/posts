import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { VK_ACCOUNT_ID } from '@/mocks/channel-store';
import { server } from '@/mocks/server';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { VkConnectionPanel } from './vk-connection-panel';

describe('VkConnectionPanel', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
  });

  it('shows account summary, permission statuses and actions', async () => {
    const onReconnect = vi.fn();
    renderWithProviders(
      <VkConnectionPanel workspaceId={PERSONAL_WORKSPACE_ID} canManage onReconnect={onReconnect} />,
    );

    expect(await screen.findByTestId('vk-connection-panel')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Подключение ВКонтакте' })).toBeInTheDocument();
    expect(screen.getByTestId(`vk-connection-state-${VK_ACCOUNT_ID}`)).toHaveTextContent('частичные права');
    expect(screen.getByTestId(`vk-linked-groups-${VK_ACCOUNT_ID}`)).toHaveTextContent('2');
    expect(screen.getByTestId(`vk-waiting-${VK_ACCOUNT_ID}`)).toHaveTextContent('2');
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-wall`)).toHaveTextContent('выдано');
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-photos`)).toHaveTextContent(
      'потеряно после обновления',
    );
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-docs`)).toHaveTextContent('не запрашивалось');
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-video`)).toHaveTextContent('не подтверждено');
    expect(screen.getByRole('button', { name: 'Проверить доступ' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Переподключить ВКонтакте' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Подробнее об ошибке' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Возобновить публикации' })).toBeInTheDocument();
  });

  it('opens a safe error explanation without tokens', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <VkConnectionPanel workspaceId={PERSONAL_WORKSPACE_ID} canManage onReconnect={vi.fn()} />,
    );

    await screen.findByTestId('vk-connection-panel');
    await user.click(screen.getByRole('button', { name: 'Подробнее об ошибке' }));

    const dialog = await screen.findByTestId('vk-connection-error-dialog');
    expect(dialog).toHaveTextContent('После обновления токена пропала часть прав.');
    expect(dialog.textContent ?? '').not.toContain('vk2.');
    expect(dialog.textContent ?? '').not.toContain('—');
  });

  it('asks for confirmation before resuming overdue publications', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <VkConnectionPanel workspaceId={PERSONAL_WORKSPACE_ID} canManage onReconnect={vi.fn()} />,
    );

    await screen.findByRole('button', { name: 'Возобновить публикации' });
    await user.click(screen.getByRole('button', { name: 'Возобновить публикации' }));

    expect(await screen.findByTestId('vk-resume-confirm-dialog')).toHaveTextContent(
      'Часть публикаций уже просрочена.',
    );
    await user.click(screen.getByTestId('vk-resume-confirm'));

    await waitFor(() => {
      expect(screen.getByTestId(`vk-waiting-${VK_ACCOUNT_ID}`)).toHaveTextContent('0');
    });
  });

  it('shows missing permission status when a scope row is absent', async () => {
    server.use(
      http.get('/api/v1/workspaces/:workspaceId/vk-connection', () =>
        HttpResponse.json({
          workspaceId: PERSONAL_WORKSPACE_ID,
          accounts: [
            {
              accountId: VK_ACCOUNT_ID,
              displayName: 'Тестовый аккаунт ВКонтакте',
              connectionState: 'PARTIAL_PERMISSIONS',
              connectionStateLabel: 'частичные права',
              lastRefreshAt: '2026-12-23T10:00:00Z',
              tokenExpiresAt: '2026-12-23T11:00:00Z',
              linkedGroupCount: 2,
              waitingPermissionsCount: 0,
              overdueWaitingCount: 0,
              scopesConfirmed: true,
              publishingPaused: false,
              canResumePublications: false,
              reauthRecommended: false,
              permissions: [
                {
                  scope: 'wall',
                  requiredForText: true,
                  granted: true,
                  status: 'granted',
                  statusLabel: 'выдано',
                },
              ],
            },
          ],
        }),
      ),
    );

    renderWithProviders(
      <VkConnectionPanel workspaceId={PERSONAL_WORKSPACE_ID} canManage onReconnect={vi.fn()} />,
    );

    expect(await screen.findByTestId(`vk-permission-${VK_ACCOUNT_ID}-wall`)).toHaveTextContent('выдано');
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-docs`)).toHaveTextContent('не выдано');
    expect(screen.getByTestId(`vk-permission-${VK_ACCOUNT_ID}-docs`)).not.toHaveTextContent('нет данных');
  });

  it('hides manage actions without channels.manage', async () => {
    renderWithProviders(
      <VkConnectionPanel
        workspaceId={PERSONAL_WORKSPACE_ID}
        canManage={false}
        onReconnect={vi.fn()}
      />,
    );

    await screen.findByTestId('vk-connection-panel');
    expect(screen.queryByRole('button', { name: 'Проверить доступ' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Переподключить ВКонтакте' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Возобновить публикации' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Подробнее об ошибке' })).toBeInTheDocument();
  });
});
