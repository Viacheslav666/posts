import { expect, test, type Page } from '@playwright/test';

/**
 * Community Messages: per-group connect/disconnect and VK implicit callback
 * with access_token_<groupId> and no fragment state.
 */
test.describe('Community messages', () => {
  test.describe.configure({ timeout: 90_000, mode: 'serial' });
  const demoWorkspace = '019a0000-0002-7000-8000-000000000002';
  const vkNewsChannel = '019a0000-chan-7000-8000-000000000001';
  const vkNoStoriesChannel = '019a0000-chan-7000-8000-000000000008';

  async function waitForAppReady(page: Page) {
    await expect(page.getByRole('status').filter({ hasText: 'Загрузка…' })).toHaveCount(0, {
      timeout: 45_000,
    });
  }

  async function login(page: Page) {
    await page.goto('/login', { waitUntil: 'domcontentloaded' });
    await waitForAppReady(page);
    await page.getByLabel('Эл. почта').fill('demo@posts.app');
    await page.getByLabel('Пароль', { exact: true }).fill('Password1!');
    await page.getByRole('button', { name: 'Войти' }).click();
    await page.waitForURL(/\/app\//, { timeout: 30_000, waitUntil: 'domcontentloaded' });
  }

  async function openMessages(page: Page) {
    await page.goto(`/app/${demoWorkspace}/messages`, { waitUntil: 'domcontentloaded' });
    await waitForAppReady(page);
    await expect(page.getByRole('heading', { name: 'Сообщения сообществ' })).toBeVisible({
      timeout: 20_000,
    });
  }

  test('connects and disconnects community messages per group', async ({ page }) => {
    await login(page);
    await openMessages(page);

    await page.getByTestId('community-messages-connect').click();
    await expect(page.getByTestId('community-messages-connect-dialog')).toBeVisible();
    await expect(page.getByTestId(`community-messages-disconnect-${vkNewsChannel}`)).toBeVisible();
    await expect(page.getByTestId(`community-messages-connect-${vkNoStoriesChannel}`)).toBeVisible();

    page.once('dialog', (dialog) => dialog.accept());
    await page.getByTestId(`community-messages-disconnect-${vkNewsChannel}`).click();
    await expect(page.getByTestId(`community-messages-connect-${vkNewsChannel}`)).toBeVisible();
    await expect(page.getByTestId(`community-messages-connect-${vkNoStoriesChannel}`)).toBeVisible();

    await page.getByTestId(`community-messages-connect-${vkNewsChannel}`).click();
    await page.waitForURL(new RegExp(`/app/${demoWorkspace}/messages/?$`), {
      timeout: 30_000,
      waitUntil: 'domcontentloaded',
    });
    await waitForAppReady(page);
    await expect(page.getByTestId('community-messages-page')).toBeVisible({ timeout: 30_000 });
    await page.getByTestId('community-messages-connect').click();
    await expect(page.getByTestId(`community-messages-disconnect-${vkNewsChannel}`)).toBeVisible();
    await expect(page.getByTestId(`community-messages-connect-${vkNoStoriesChannel}`)).toBeVisible();
  });

  test('callback accepts VK access_token_<groupId> without fragment state', async ({ page }) => {
    await login(page);
    await openMessages(page);

    await page.evaluate((workspaceId) => {
      window.sessionStorage.setItem(
        'posts.community-messages.oauth',
        JSON.stringify({
          workspaceId,
          state: 'msw-state',
          vkGroupId: 501,
        }),
      );
    }, demoWorkspace);

    await page.goto('/channels/connect/vk/callback#access_token_501=vk-community-messages&expires_in=0', {
      waitUntil: 'domcontentloaded',
    });
    await waitForAppReady(page);
    await expect(page.getByText('Нет кода OAuth')).toHaveCount(0);
    await page.waitForURL(new RegExp(`/app/${demoWorkspace}/messages/?$`), {
      timeout: 30_000,
      waitUntil: 'domcontentloaded',
    });
    await expect(page.getByTestId('community-messages-page')).toBeVisible();
  });
});
