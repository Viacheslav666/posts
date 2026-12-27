import { screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { server } from '@/mocks/server';
import { renderWithProviders } from '@/test/render';

import { OauthCallbackPage } from './oauth-callback-page';

const push = vi.fn();
const replace = vi.fn();
let searchParams = new URLSearchParams();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push, replace, prefetch: vi.fn() }),
  useSearchParams: () => searchParams,
}));

describe('OauthCallbackPage', () => {
  beforeEach(() => {
    push.mockReset();
    replace.mockReset();
    window.sessionStorage.clear();
    window.location.hash = '';
  });

  it('forwards device_id to channel connect callback and returns to channels', async () => {
    const bodies: unknown[] = [];
    server.use(
      http.post('*/api/v1/channels/connect/vk/callback', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          items: [
            {
              id: '019a0000-0001-7000-8000-000000000099',
              workspaceId: '019a0000-0002-7000-8000-000000000002',
              network: 'vk',
              status: 'active',
              type: 'group',
              title: 'G',
              externalId: '-1',
            },
          ],
          hasMore: false,
          notice: 'Лимит тарифа 3',
          skippedGroups: ['Группа 4 (-4)'],
          workspaceId: '019a0000-0002-7000-8000-000000000002',
        });
      }),
    );

    searchParams = new URLSearchParams({
      code: 'vk-code',
      state: 'connect-state',
      device_id: 'vk-device',
    });

    renderWithProviders(<OauthCallbackPage network="vk" />);

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toMatchObject({
      code: 'vk-code',
      state: 'connect-state',
      deviceId: 'vk-device',
    });
    expect(await screen.findByTestId('oauth-callback-done')).toBeInTheDocument();
    expect(screen.getByText('Группа 4 (-4)')).toBeInTheDocument();
    expect(screen.getByRole('link')).toHaveAttribute('href', '/app/019a0000-0002-7000-8000-000000000002/billing');
  });

  it('shows Russian error when VK returns access_denied', async () => {
    searchParams = new URLSearchParams({ error: 'access_denied' });
    renderWithProviders(<OauthCallbackPage network="vk" workspaceId="019a0000-0002-7000-8000-000000000002" />);
    expect(await screen.findByText(/Вы отменили авторизацию VK/)).toBeInTheDocument();
  });

  it('finishes community messages OAuth when VK returns an implicit token', async () => {
    const bodies: unknown[] = [];
    window.sessionStorage.setItem(
      'posts.community-messages.oauth',
      JSON.stringify({
        workspaceId: '019a0000-0002-7000-8000-000000000002',
        state: 'community-state',
      }),
    );
    window.location.hash = '#access_token=vk-community-messages&state=community-state';
    server.use(
      http.post('*/api/v1/workspaces/:workspaceId/community-messages/oauth/callback', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          id: '019a0000-cmsg-7000-8000-000000000001',
          workspaceId: '019a0000-0002-7000-8000-000000000002',
          vkGroupId: 501,
          title: 'Сообщество Posts',
          status: 'active',
        });
      }),
    );

    renderWithProviders(<OauthCallbackPage network="vk" />);

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toMatchObject({
      accessToken: 'vk-community-messages',
      state: 'community-state',
    });
    await waitFor(() => {
      expect(replace).toHaveBeenCalledWith('/app/019a0000-0002-7000-8000-000000000002/messages');
    });
  });

  it('finishes community messages OAuth from access_token_<groupId> without fragment state', async () => {
    const bodies: unknown[] = [];
    window.sessionStorage.setItem(
      'posts.community-messages.oauth',
      JSON.stringify({
        workspaceId: '019a0000-0002-7000-8000-000000000002',
        state: 'community-state',
        vkGroupId: 503,
      }),
    );
    window.location.hash = '#access_token_501=token-501&access_token_503=token-503&expires_in=0';
    server.use(
      http.post('*/api/v1/workspaces/:workspaceId/community-messages/oauth/callback', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          id: '019a0000-cmsg-7000-8000-000000000001',
          workspaceId: '019a0000-0002-7000-8000-000000000002',
          vkGroupId: 503,
          title: 'VK без stories',
          status: 'active',
        });
      }),
    );

    renderWithProviders(<OauthCallbackPage network="vk" />);

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toMatchObject({
      accessToken: 'token-503',
      accessTokens: ['token-501', 'token-503'],
      state: 'community-state',
    });
    await waitFor(() => {
      expect(replace).toHaveBeenCalledWith('/app/019a0000-0002-7000-8000-000000000002/messages');
    });
    expect(screen.queryByText('VK не вернул ключ доступа. Повторите подключение.')).not.toBeInTheDocument();
  });

  it('shows the VK fragment error instead of a missing OAuth code', async () => {
    window.sessionStorage.setItem(
      'posts.community-messages.oauth',
      JSON.stringify({
        workspaceId: '019a0000-0002-7000-8000-000000000002',
        state: 'community-state',
        vkGroupId: 501,
      }),
    );
    window.location.hash = '#error=access_denied&error_description=User denied your request';
    renderWithProviders(<OauthCallbackPage network="vk" />);
    expect(await screen.findByText(/Вы отменили авторизацию VK/)).toBeInTheDocument();
    expect(screen.queryByText('Нет кода OAuth')).not.toBeInTheDocument();
    expect(screen.getByRole('link')).toHaveAttribute('href', '/app/019a0000-0002-7000-8000-000000000002/messages');
  });

  it('rejects a fragment state that does not match the saved community session', async () => {
    window.sessionStorage.setItem(
      'posts.community-messages.oauth',
      JSON.stringify({
        workspaceId: '019a0000-0002-7000-8000-000000000002',
        state: 'community-state',
        vkGroupId: 501,
      }),
    );
    window.location.hash = '#access_token_501=token-501&state=other-state';
    renderWithProviders(<OauthCallbackPage network="vk" />);
    expect(await screen.findByText(/Сессия подключения не совпадает/)).toBeInTheDocument();
    expect(screen.getByRole('link')).toHaveAttribute('href', '/app/019a0000-0002-7000-8000-000000000002/messages');
  });
});