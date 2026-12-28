import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetVkToolsStore } from '@/mocks/vk-tools-store';
import {
  failWallAuditDeletes,
  resetWallAuditStore,
  seedWallAuditFailedFinding,
  seedWallAuditFindings,
  seedWallAuditFindingsWithAd,
  seedWallAuditQueuedFinding,
  seedWallAuditQueuedDeletion,
} from '@/mocks/wall-audit-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { DeleteToolPage } from './delete-tool-page';
import { GroupsExportPage } from './groups-export-page';
import { JobProgressCard } from './job-progress-card';
import { ResolveIdPage } from './resolve-id-page';
import { ToolsHubPage } from './tools-hub-page';
import { WallAuditFindingsPage } from './wall-audit-findings-page';
import { WallAuditPage } from './wall-audit-page';
import { WallDeletePage } from './wall-delete-page';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
  usePathname: () => `/app/${PERSONAL_WORKSPACE_ID}/tools`,
}));

describe('VK tools pages', () => {
  beforeEach(() => {
    resetVkToolsStore();
    resetWallAuditStore();
    setAccessToken('msw.access.token');
  });

  it('lists useful tools on the hub', async () => {
    renderWithProviders(<ToolsHubPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('tools-hub-page')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-resolve-id')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-wall-delete')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-wall-audit')).toBeInTheDocument();
    expect(screen.getByTestId('tools-card-wall-audit/findings')).toBeInTheDocument();
    expect(screen.getByText('Полезные инструменты')).toBeInTheDocument();
  });

  it('resolves a VK screen name to a numeric id', async () => {
    const user = userEvent.setup();
    renderWithProviders(<ResolveIdPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await user.type(await screen.findByTestId('tools-resolve-input'), 'https://vk.com/durov');
    await user.click(screen.getByTestId('tools-resolve-submit'));
    expect(await screen.findByTestId('tools-resolve-result')).toBeInTheDocument();
    expect(screen.getByTestId('tools-resolve-id')).toHaveTextContent('1');
    expect(screen.getByTestId('tools-resolve-owner-id')).toHaveTextContent('1');
    expect(screen.getByTestId('tools-resolve-original-url')).toHaveTextContent('https://vk.ru/id1');
    expect(screen.getByTestId('tools-resolve-display-url')).toHaveTextContent('https://vk.ru/');
    expect(screen.getByText('Тип: пользователь')).toBeInTheDocument();
  });

  it('copies a resolved id and shows copied feedback', async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    renderWithProviders(<ResolveIdPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await user.type(await screen.findByTestId('tools-resolve-input'), 'https://vk.com/durov');
    await user.click(screen.getByTestId('tools-resolve-submit'));
    await screen.findByTestId('tools-resolve-result');
    await user.click(screen.getByTestId('tools-resolve-id-copy'));
    expect(writeText).toHaveBeenCalledWith('1');
    expect(await screen.findByText('Скопировано')).toBeInTheDocument();
  });

  it('searches communities and requires preview plus confirmation before wall delete', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallDeletePage workspaceId={PERSONAL_WORKSPACE_ID} />);
    await waitFor(() => {
      expect(screen.getByTestId('tools-channel-select')).toBeInTheDocument();
    });
    await user.type(screen.getByTestId('tools-channel-search'), 'новости');
    expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    expect(screen.getByTestId('tools-wall-warning')).toHaveTextContent('восстановить невозможно');
    expect(screen.getByTestId('tools-wall-limit')).toHaveAttribute('max', '1000');
    expect(screen.getByTestId('tools-wall-limit-hint')).toHaveTextContent(
      'Максимум 1000 за один запуск. Защита от капчи и лимитов VK.',
    );
    expect(screen.getByTestId('tools-start-delete')).toBeDisabled();
    await user.click(screen.getByTestId('tools-preview'));
    expect(await screen.findByTestId('tools-preview-result')).toHaveTextContent('Найдено: 3');
    await user.click(screen.getByTestId('tools-start-delete'));
    expect(screen.getByText('Будет удалено постов: 3. Удалённые записи восстановить невозможно.')).toBeInTheDocument();
    await user.click(screen.getByTestId('tools-confirm-delete'));
    expect(await screen.findByTestId('tools-job-card')).toBeInTheDocument();
  });

  it('starts the wall audit robot with trigger words and ads search', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-page')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-posted-from')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-posted-to')).toBeInTheDocument();
    const groups = screen.getByTestId('wall-audit-groups');
    expect(groups).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-page').lastElementChild).toBe(groups);
    expect(
      screen.getByTestId('wall-audit-start').compareDocumentPosition(groups) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(
      screen.getByTestId('wall-audit-reset').compareDocumentPosition(groups) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    await user.click(screen.getByTestId('wall-audit-preset-month'));
    await user.type(screen.getByTestId('wall-audit-triggers'), 'займ');
    await user.click(screen.getByTestId('wall-audit-search-ads'));
    await user.click(screen.getByTestId('wall-audit-start'));
    expect(await screen.findByTestId('wall-audit-progress')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-page').lastElementChild).toBe(screen.getByTestId('wall-audit-groups'));
    expect(
      screen.getByTestId('wall-audit-progress').compareDocumentPosition(screen.getByTestId('wall-audit-groups')) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(screen.getByTestId('wall-audit-status')).toHaveTextContent('Выполняется');
    expect(screen.getByTestId('wall-audit-progress-counts')).toHaveTextContent(
      'Проанализировано: 1 из 3. Осталось: 2.',
    );
    expect(screen.getByTestId('wall-audit-groups-total')).toHaveTextContent('Всего: 3');
    await user.click(screen.getByTestId('wall-audit-stop'));
    expect(await screen.findByTestId('wall-audit-status')).toHaveTextContent('Пауза');
    await user.click(screen.getByTestId('wall-audit-start'));
    expect(await screen.findByTestId('wall-audit-status')).toHaveTextContent('Выполняется');
  }, 15000);

  it('saves updated wall audit settings and drops findings from removed triggers', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-page')).toBeInTheDocument();
    await user.type(screen.getByTestId('wall-audit-triggers'), 'займ');
    await user.click(screen.getByTestId('wall-audit-start'));
    expect(await screen.findByTestId('wall-audit-status')).toHaveTextContent('Выполняется');
    await user.click(screen.getByTestId('wall-audit-stop'));
    expect(await screen.findByTestId('wall-audit-status')).toHaveTextContent('Пауза');
    expect(screen.getByTestId('wall-audit-triggers')).not.toBeDisabled();
    await user.clear(screen.getByTestId('wall-audit-triggers'));
    await user.type(screen.getByTestId('wall-audit-triggers'), 'кредит');
    await user.click(screen.getByTestId('wall-audit-save'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-triggers')).toHaveValue('кредит');
    });
  }, 15000);

  it('highlights advertising findings and can hide a selected post', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    expect(await screen.findByText('Реклама · ERID 2VtzqwTest')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000002')).toHaveClass('bg-amber-100/80');
    expect(screen.getByTestId('wall-audit-findings-total')).toHaveTextContent('Всего: 2');
    expect(screen.getByTestId('wall-audit-page-size')).toHaveValue('25');
    expect(screen.getByTestId('wall-audit-page-size')).toHaveTextContent('500');
    expect(screen.getByTestId('wall-audit-page-size')).toHaveTextContent('1000');
    await user.click(screen.getByTestId('wall-audit-select-all'));
    await user.click(screen.getByTestId('wall-audit-hide-selected'));
    await waitFor(() => {
      expect(screen.getByText('Пока нет постов на проверку.')).toBeInTheDocument();
    });
  });

  it('removes selected findings from the table without deleting them from VK', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-remove-selected-from-table')).toHaveTextContent(
      'Удалить выделенные из таблицы (не удаляя из ВК)',
    );
    await user.click(await screen.findByTestId('wall-audit-select-all'));
    await user.click(screen.getByTestId('wall-audit-remove-selected-from-table'));
    await waitFor(() => {
      expect(screen.getByText('Пока нет постов на проверку.')).toBeInTheDocument();
    });
  });

  it('paginates review findings and can change the page size', async () => {
    const user = userEvent.setup();
    seedWallAuditFindings(30);
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    expect(await screen.findByTestId('wall-audit-findings-total')).toHaveTextContent('Всего: 30');
    expect(screen.getByTestId('wall-audit-page-indicator')).toHaveTextContent('Страница 1 из 2');
    expect(screen.getAllByTestId(/wall-audit-finding-/)).toHaveLength(25);
    await user.click(screen.getByTestId('wall-audit-page-next'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-page-indicator')).toHaveTextContent('Страница 2 из 2');
    });
    expect(screen.getAllByTestId(/wall-audit-finding-/)).toHaveLength(5);
    await user.selectOptions(screen.getByTestId('wall-audit-page-size'), '50');
    expect(await screen.findByTestId('wall-audit-page-indicator')).toHaveTextContent('Страница 1 из 1');
    expect(screen.getAllByTestId(/wall-audit-finding-/)).toHaveLength(30);
    await user.selectOptions(screen.getByTestId('wall-audit-page-size'), '500');
    expect(screen.getByTestId('wall-audit-page-size')).toHaveValue('500');
    await user.selectOptions(screen.getByTestId('wall-audit-page-size'), '1000');
    expect(screen.getByTestId('wall-audit-page-size')).toHaveValue('1000');
  });

  it('shows robot group progress with search, filter and selected scan start', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-groups')).toBeInTheDocument();
    expect(await screen.findByText('Posts — новости')).toBeInTheDocument();
    expect(screen.getByText('VK Витрина')).toBeInTheDocument();
    await user.type(screen.getByTestId('wall-audit-groups-search'), 'витрина');
    await waitFor(() => {
      expect(screen.queryByText('Posts — новости')).not.toBeInTheDocument();
    });
    expect(screen.getByText('VK Витрина')).toBeInTheDocument();
    await user.clear(screen.getByTestId('wall-audit-groups-search'));
    await user.click(screen.getByTestId('wall-audit-groups-select-unchecked'));
    expect(screen.getByTestId('wall-audit-groups-start')).toHaveTextContent('Запустить проверку');
    await user.type(screen.getByTestId('wall-audit-triggers'), 'займ');
    await user.click(screen.getByTestId('wall-audit-groups-start'));
    expect(await screen.findByTestId('wall-audit-progress')).toBeInTheDocument();
  }, 15000);

  it('clears review results without deleting posts from VK', async () => {
    const user = userEvent.setup();
    seedWallAuditQueuedFinding();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000004')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-findings-total')).toHaveTextContent('Всего: 3');
    await user.click(screen.getByTestId('wall-audit-clear-results'));
    expect(
      screen.getByText(
        'Список постов на проверку будет очищен. Посты во ВКонтакте останутся. Прогресс проверки групп сбросится, и следующий запуск проверит все группы заново.',
      ),
    ).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-confirm-clear-results'));
    await waitFor(() => {
      expect(screen.getByText('Пока нет постов на проверку.')).toBeInTheDocument();
    });
  });

  it('stops queued VK deletions and returns those posts to review', async () => {
    const user = userEvent.setup();
    seedWallAuditQueuedDeletion();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-status-019a0000-find-7000-8000-000000000001')).toHaveTextContent(
      'Удаляем из ВК',
    );
    expect(screen.getByTestId('wall-audit-stop-deletions')).toHaveTextContent('Остановить удаления');
    await user.click(screen.getByTestId('wall-audit-stop-deletions'));
    await waitFor(() => {
      expect(screen.queryByTestId('wall-audit-stop-deletions')).not.toBeInTheDocument();
    });
    expect(screen.queryByTestId('wall-audit-status-019a0000-find-7000-8000-000000000001')).not.toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).toBeInTheDocument();
  });

  it('asks for confirmation before deleting a review post from VK', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    await user.click(await screen.findByTestId('wall-audit-delete-019a0000-find-7000-8000-000000000001'));
    expect(
      screen.getByText(
        'Пост будет удалён из ВКонтакте. Строка останется в таблице со статусом удаления. Восстановить запись невозможно.',
      ),
    ).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-confirm-delete-single'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).toBeInTheDocument();
    });
    expect(screen.getByTestId('wall-audit-status-019a0000-find-7000-8000-000000000001')).toHaveTextContent(
      'Пост удалён из ВК',
    );
  });

  it('deletes all selected review posts after confirmation', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    await user.click(await screen.findByTestId('wall-audit-select-all'));
    await user.click(screen.getByTestId('wall-audit-delete-selected'));
    await user.click(screen.getByTestId('wall-audit-confirm-delete-selected'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-status-019a0000-find-7000-8000-000000000001')).toHaveTextContent(
        'Пост удалён из ВК',
      );
    });
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000002')).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-hide-deleted'));
    await waitFor(() => {
      expect(screen.getByText('Пока нет постов на проверку.')).toBeInTheDocument();
    });
  });

  it('moves a failed VK delete to not deleted instead of leaving it deleting', async () => {
    const user = userEvent.setup();
    failWallAuditDeletes();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    await user.click(await screen.findByTestId('wall-audit-delete-019a0000-find-7000-8000-000000000001'));
    await user.click(screen.getByTestId('wall-audit-confirm-delete-single'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-status-019a0000-find-7000-8000-000000000001')).toHaveTextContent(
        'Пост не удалён из ВК',
      );
    });
    expect(screen.queryByText('Удаляем из ВК')).not.toBeInTheDocument();
    expect(screen.getByText('Недостаточно прав для удаления поста')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-delete-019a0000-find-7000-8000-000000000001')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-hide-019a0000-find-7000-8000-000000000001')).toBeInTheDocument();
  });

  it('removes a deleting row from the table without deleting it from VK', async () => {
    const user = userEvent.setup();
    seedWallAuditQueuedFinding();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000004')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-status-019a0000-find-7000-8000-000000000004')).toHaveTextContent(
      'Удаляем из ВК',
    );
    expect(screen.getByTestId('wall-audit-hide-019a0000-find-7000-8000-000000000004')).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-select-all'));
    await user.click(screen.getByTestId('wall-audit-remove-selected-from-table'));
    await waitFor(() => {
      expect(screen.getByText('Пока нет постов на проверку.')).toBeInTheDocument();
    });
  });

  it('clears deleting and failed rows from the review table', async () => {
    const user = userEvent.setup();
    seedWallAuditQueuedFinding();
    seedWallAuditFailedFinding();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000004')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000003')).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-clear-table'));
    await user.click(screen.getByTestId('wall-audit-confirm-clear-table'));
    await waitFor(() => {
      expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000004')).not.toBeInTheDocument();
    });
    expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000003')).not.toBeInTheDocument();
    expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).not.toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000002')).toBeInTheDocument();
  });

  it('keeps failed VK deletions in the table and can select them for retry', async () => {
    const user = userEvent.setup();
    seedWallAuditFailedFinding();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000003')).toBeInTheDocument();
    expect(screen.getByTestId('wall-audit-status-019a0000-find-7000-8000-000000000003')).toHaveTextContent(
      'Пост не удалён из ВК',
    );
    expect(screen.getByText('Недостаточно прав для удаления поста')).toBeInTheDocument();
    expect(screen.getByText('Код VK: 15')).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-select-failed'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-status-filter')).toHaveValue('delete_failed');
    });
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000003')).toBeInTheDocument();
    expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).not.toBeInTheDocument();
  });

  it('clears non-ad findings from the table without removing ads', async () => {
    const user = userEvent.setup();
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    await user.click(await screen.findByTestId('wall-audit-clear-table'));
    expect(screen.getByTestId('wall-audit-clear-table')).toHaveTextContent(
      'Очистить таблицу от НЕрекламных постов',
    );
    expect(
      screen.getByText(
        'Посты будут убраны только из этой таблицы и останутся во ВКонтакте. Рекламные посты останутся в таблице.',
      ),
    ).toBeInTheDocument();
    await user.click(screen.getByTestId('wall-audit-confirm-clear-table'));
    await waitFor(() => {
      expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).not.toBeInTheDocument();
    });
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000002')).toBeInTheDocument();
    expect(screen.getByText('Реклама · ERID 2VtzqwTest')).toBeInTheDocument();
  });

  it('clears every non-ad finding across pages and groups', async () => {
    const user = userEvent.setup();
    seedWallAuditFindingsWithAd(30);
    renderWithProviders(<WallAuditFindingsPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('wall-audit-findings-page')).toBeInTheDocument();
    expect(await screen.findByTestId('wall-audit-findings-total')).toHaveTextContent('Всего: 31');
    expect(screen.getByTestId('wall-audit-page-indicator')).toHaveTextContent('Страница 1 из 2');
    await user.click(screen.getByTestId('wall-audit-page-next'));
    await waitFor(() => {
      expect(screen.getByTestId('wall-audit-page-indicator')).toHaveTextContent('Страница 2 из 2');
    });
    await user.click(screen.getByTestId('wall-audit-clear-table'));
    await user.click(screen.getByTestId('wall-audit-confirm-clear-table'));
    await waitFor(
      () => {
        expect(screen.getByTestId('wall-audit-findings-total')).toHaveTextContent('Всего: 1');
      },
      { timeout: 5000 },
    );
    expect(screen.getByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000099')).toBeInTheDocument();
    expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000001')).not.toBeInTheDocument();
    expect(screen.queryByTestId('wall-audit-finding-019a0000-find-7000-8000-000000000030')).not.toBeInTheDocument();
  });

  it('caps photo cleanup at 1000 items per launch', async () => {
    renderWithProviders(<DeleteToolPage workspaceId={PERSONAL_WORKSPACE_ID} kind="photos" />);
    expect(await screen.findByTestId('tools-limit')).toHaveAttribute('max', '1000');
    expect(screen.getByTestId('tools-limit-hint')).toHaveTextContent(
      'Максимум 1000 за один запуск. Защита от капчи и лимитов VK.',
    );
  });

  it('shows a partial report when VK pauses the job', () => {
    renderWithProviders(
      <JobProgressCard
        job={{
          id: 'job-1',
          tool: 'wall_delete',
          status: 'paused_captcha',
          matchedCount: 10,
          processedCount: 4,
          deletedCount: 4,
          failedCount: 0,
        }}
        canManage
        onCancel={() => undefined}
        onResume={() => undefined}
      />,
    );
    expect(screen.getByTestId('tools-job-partial')).toHaveTextContent('Обработано: 4');
    expect(screen.getByTestId('tools-job-partial')).toHaveTextContent('осталось: 6');
    expect(screen.getByTestId('tools-job-pause-hint')).toHaveTextContent('Сделайте паузу и продолжите');
  });

  it('exports the VK groups list as CSV and XLSX with subscriber counts', async () => {
    const user = userEvent.setup();
    const downloads: string[] = [];
    const createObjectURL = vi.fn(() => 'blob:groups-export');
    const revokeObjectURL = vi.fn();
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: createObjectURL });
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: revokeObjectURL });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function mockClick(
      this: HTMLAnchorElement,
    ) {
      downloads.push(this.download);
    });

    renderWithProviders(<GroupsExportPage workspaceId={PERSONAL_WORKSPACE_ID} />);
    expect(await screen.findByTestId('tools-export-page')).toBeInTheDocument();
    expect(await screen.findByText('Количество подписчиков')).toBeInTheDocument();
    expect(screen.getByTestId('tools-export-download')).toHaveTextContent('Скачать CSV');
    expect(screen.getByTestId('tools-export-download-xlsx')).toHaveTextContent('Скачать XLSX');
    expect(screen.getAllByText('1000').length).toBeGreaterThan(0);

    await user.click(screen.getByTestId('tools-export-download'));
    await waitFor(() => {
      expect(downloads).toContain('vk-groups.csv');
    });
    await user.click(screen.getByTestId('tools-export-download-xlsx'));
    await waitFor(() => {
      expect(downloads).toContain('vk-groups.xlsx');
    });
    click.mockRestore();
  });
});
