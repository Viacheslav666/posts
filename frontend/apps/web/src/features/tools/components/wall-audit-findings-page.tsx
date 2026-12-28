'use client';

import type { WallAuditFinding } from '@posts/api-client';
import { Button, ConfirmActionDialog, EmptyState } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useEffect, useMemo, useState } from 'react';

import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  clearWallAuditFindings,
  clearWallAuditResults,
  deleteWallAuditFindings,
  getWallAudit,
  hideDeletedWallAuditFindings,
  hideWallAuditFindings,
  listWallAuditFindings,
  stopWallAuditDeletions,
} from '../api/wall-audit-api';

const PAGE_SIZES = [25, 50, 100, 500, 1000] as const;

const MONTHS = [
  'январь',
  'февраль',
  'март',
  'апрель',
  'май',
  'июнь',
  'июль',
  'август',
  'сентябрь',
  'октябрь',
  'ноябрь',
  'декабрь',
];

function monthLabel(value: string): string {
  const [year, month] = value.split('-');
  const index = Number(month) - 1;
  if (!year || index < 0 || index > 11) {
    return value;
  }
  return `${MONTHS[index]} ${year}`;
}

function formatDate(value: string | undefined): string {
  if (!value) return '';
  return new Date(value).toLocaleString('ru-RU');
}

function canRetryDelete(item: WallAuditFinding): boolean {
  return item.status === 'pending' || item.status === 'delete_failed';
}

function isAdFinding(item: WallAuditFinding): boolean {
  return Boolean(item.ad || item.erid);
}

export function WallAuditFindingsPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const canManage = useCan('channels.manage', workspaceId);
  const queryClient = useQueryClient();
  const [sort, setSort] = useState<'newest' | 'oldest'>('newest');
  const [month, setMonth] = useState('all');
  const [statusFilter, setStatusFilter] = useState<'all' | 'pending' | 'deleted' | 'delete_failed'>('all');
  const [pageSize, setPageSize] = useState<(typeof PAGE_SIZES)[number]>(25);
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<string[]>([]);
  const [confirm, setConfirm] = useState<'selected' | 'non-ads' | 'single' | 'clear' | 'clear-results' | null>(null);
  const [pendingDeleteId, setPendingDeleteId] = useState<string | null>(null);
  const offset = page * pageSize;

  const findingsQuery = useQuery({
    queryKey: queryKeys.tools.wallAuditFindings(workspaceId, {
      month,
      sort,
      status: statusFilter,
      limit: pageSize,
      offset,
    }),
    queryFn: () =>
      listWallAuditFindings(workspaceId, { month, sort, status: statusFilter, limit: pageSize, offset }),
    enabled: canView,
    refetchInterval: 4000,
    placeholderData: (previous) => previous,
  });
  const jobQuery = useQuery({
    queryKey: queryKeys.tools.wallAudit(workspaceId),
    queryFn: () => getWallAudit(workspaceId),
    enabled: canView,
    refetchInterval: 4000,
  });
  const items = findingsQuery.data?.items ?? [];
  const total = findingsQuery.data?.total ?? 0;
  const months = findingsQuery.data?.months ?? [];
  const pageCount = Math.max(1, Math.ceil(total / pageSize) || 1);
  const hasQueuedDeletes =
    Boolean(jobQuery.data?.job?.deleteRequested) ||
    items.some((item) => item.status === 'delete_queued' || item.status === 'deleting');

  useEffect(() => {
    setPage(0);
    setSelected([]);
  }, [month, sort, pageSize]);

  useEffect(() => {
    if (!findingsQuery.data || findingsQuery.isPlaceholderData) {
      return;
    }
    if (page > 0 && page >= pageCount) {
      setPage(pageCount - 1);
    }
  }, [findingsQuery.data, findingsQuery.isPlaceholderData, page, pageCount]);
  const selectedSet = useMemo(() => new Set(selected), [selected]);
  const allSelected = items.length > 0 && items.every((item) => item.id && selectedSet.has(item.id));

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.tools.all(workspaceId) });
    setSelected([]);
  };
  const hideMutation = useMutation({
    mutationFn: (ids: string[]) => hideWallAuditFindings(workspaceId, { ids }),
    onSuccess: invalidate,
  });
  const deleteMutation = useMutation({
    mutationFn: (payload: { ids?: string[]; skipAds?: boolean; allActive?: boolean }) =>
      deleteWallAuditFindings(workspaceId, { ...payload, confirm: true }),
    onSuccess: () => {
      setConfirm(null);
      setPendingDeleteId(null);
      invalidate();
    },
  });
  const hideDeletedMutation = useMutation({
    mutationFn: () => hideDeletedWallAuditFindings(workspaceId),
    onSuccess: invalidate,
  });
  const stopDeletionsMutation = useMutation({
    mutationFn: () => stopWallAuditDeletions(workspaceId),
    onSuccess: invalidate,
  });
  const clearMutation = useMutation({
    mutationFn: () => clearWallAuditFindings(workspaceId),
    onSuccess: () => {
      setConfirm(null);
      setPage(0);
      invalidate();
    },
  });
  const clearResultsMutation = useMutation({
    mutationFn: () => clearWallAuditResults(workspaceId, { confirm: true }),
    onSuccess: () => {
      setConfirm(null);
      invalidate();
    },
  });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  const toggleAll = () => {
    if (allSelected) {
      setSelected([]);
      return;
    }
    setSelected(items.map((item) => item.id ?? '').filter(Boolean));
  };

  const toggleOne = (id: string) => {
    setSelected((current) => (current.includes(id) ? current.filter((item) => item !== id) : [...current, id]));
  };

  const selectFailed = () => {
    setStatusFilter('delete_failed');
    setSelected(items.filter((item) => item.status === 'delete_failed' && item.id).map((item) => item.id as string));
  };

  return (
    <div className="space-y-6" data-testid="wall-audit-findings-page">
      <div>
        <h1 className="text-2xl font-semibold">Посты на проверку</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Посты с триггерными словами и рекламные записи с ERID. Рекламные строки выделены цветом.
        </p>
        <p className="mt-2 text-sm">
          <Link className="text-primary underline" href={`/app/${workspaceId}/tools/wall-audit`}>
            К настройкам робота
          </Link>
        </p>
      </div>

      <div className="flex flex-wrap items-end gap-3">
        <label className="space-y-1 text-sm">
          <span className="font-medium">Сортировка по дате</span>
          <select
            className="h-10 rounded-md border border-border bg-background px-3"
            value={sort}
            onChange={(event) => setSort(event.target.value as 'newest' | 'oldest')}
            data-testid="wall-audit-sort"
          >
            <option value="newest">Сначала новые</option>
            <option value="oldest">Сначала старые</option>
          </select>
        </label>
        <label className="space-y-1 text-sm">
          <span className="font-medium">Месяц</span>
          <select
            className="h-10 rounded-md border border-border bg-background px-3"
            value={month}
            onChange={(event) => setMonth(event.target.value)}
            data-testid="wall-audit-month"
          >
            <option value="all">Все месяцы</option>
            {months.map((value) => (
              <option key={value} value={value}>
                {monthLabel(value)}
              </option>
            ))}
          </select>
        </label>
        <label className="space-y-1 text-sm">
          <span className="font-medium">Статус</span>
          <select
            className="h-10 rounded-md border border-border bg-background px-3"
            value={statusFilter}
            onChange={(event) => {
              setStatusFilter(event.target.value as 'all' | 'pending' | 'deleted' | 'delete_failed');
              setSelected([]);
              setPage(0);
            }}
            data-testid="wall-audit-status-filter"
          >
            <option value="all">Все</option>
            <option value="pending">Новые</option>
            <option value="deleted">Удалён из ВК</option>
            <option value="delete_failed">Не удалён из ВК</option>
          </select>
        </label>
        <label className="space-y-1 text-sm">
          <span className="font-medium">На странице</span>
          <select
            className="h-10 rounded-md border border-border bg-background px-3"
            value={pageSize}
            onChange={(event) => setPageSize(Number(event.target.value) as (typeof PAGE_SIZES)[number])}
            data-testid="wall-audit-page-size"
          >
            {PAGE_SIZES.map((size) => (
              <option key={size} value={size}>
                {size}
              </option>
            ))}
          </select>
        </label>
        <p className="text-sm text-muted-foreground" data-testid="wall-audit-findings-total">
          Всего: {total}
        </p>
      </div>

      {canManage ? (
        <div className="flex flex-wrap gap-2" data-testid="wall-audit-bulk-actions">
          <Button
            type="button"
            variant="outline"
            disabled={selected.length === 0 || hideMutation.isPending}
            data-testid="wall-audit-hide-selected"
            onClick={() => hideMutation.mutate(selected)}
          >
            Оставить и скрыть
          </Button>
          <Button
            type="button"
            variant="outline"
            disabled={selected.length === 0 || hideMutation.isPending}
            data-testid="wall-audit-remove-selected-from-table"
            onClick={() => hideMutation.mutate(selected)}
          >
            Удалить выделенные из таблицы (не удаляя из ВК)
          </Button>
          <Button
            type="button"
            variant="outline"
            disabled={selected.length === 0}
            data-testid="wall-audit-delete-selected"
            onClick={() => setConfirm('selected')}
          >
            Удалить все выделенные посты
          </Button>
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-delete-non-ads"
            onClick={() => setConfirm('non-ads')}
          >
            Удалить все посты кроме рекламных
          </Button>
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-select-failed"
            onClick={selectFailed}
          >
            Выбрать не удалённые из ВК
          </Button>
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-clear-table"
            disabled={clearMutation.isPending}
            onClick={() => setConfirm('clear')}
          >
            Очистить таблицу от НЕрекламных постов
          </Button>
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-hide-deleted"
            disabled={hideDeletedMutation.isPending}
            onClick={() => hideDeletedMutation.mutate()}
          >
            Удалить все посты удалённые из ВК
          </Button>
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-clear-results"
            onClick={() => setConfirm('clear-results')}
          >
            Очистить все результаты
          </Button>
          {hasQueuedDeletes ? (
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-stop-deletions"
              disabled={stopDeletionsMutation.isPending}
              onClick={() => stopDeletionsMutation.mutate()}
            >
              Остановить удаления
            </Button>
          ) : null}
        </div>
      ) : null}

      {findingsQuery.error ? <p className="text-sm text-destructive">{getErrorMessage(findingsQuery.error)}</p> : null}
      {deleteMutation.error ? (
        <p className="text-sm text-destructive" data-testid="wall-audit-delete-error">
          {getErrorMessage(deleteMutation.error)}
        </p>
      ) : null}
      {clearMutation.error ? (
        <p className="text-sm text-destructive" data-testid="wall-audit-clear-error">
          {getErrorMessage(clearMutation.error)}
        </p>
      ) : null}
      {hideDeletedMutation.error ? (
        <p className="text-sm text-destructive">{getErrorMessage(hideDeletedMutation.error)}</p>
      ) : null}
      {stopDeletionsMutation.error ? (
        <p className="text-sm text-destructive" data-testid="wall-audit-stop-deletions-error">
          {getErrorMessage(stopDeletionsMutation.error)}
        </p>
      ) : null}
      {clearResultsMutation.error ? (
        <p className="text-sm text-destructive">{getErrorMessage(clearResultsMutation.error)}</p>
      ) : null}
      {jobQuery.data?.job?.errorMessage ? (
        <p className="text-sm text-destructive" data-testid="wall-audit-job-error">
          {jobQuery.data.job.errorMessage}
        </p>
      ) : null}
      {jobQuery.data?.job?.deleteRequested ? (
        <p className="text-sm text-muted-foreground" data-testid="wall-audit-delete-progress">
          Удаляем выбранные посты из ВКонтакте. Дождитесь подтверждения VK.
        </p>
      ) : null}

      <div className="overflow-x-auto rounded-lg border border-border">
        <table className="min-w-full text-sm">
          <thead className="bg-muted/50 text-left">
            <tr>
              <th className="px-3 py-2">
                <input
                  type="checkbox"
                  checked={allSelected}
                  onChange={toggleAll}
                  aria-label="Выбрать все"
                  data-testid="wall-audit-select-all"
                />
              </th>
              <th className="px-3 py-2">Сообщество</th>
              <th className="px-3 py-2">Пост</th>
              <th className="px-3 py-2">Триггер</th>
              <th className="px-3 py-2">Дата</th>
              <th className="px-3 py-2">Статус</th>
              <th className="px-3 py-2">Действия</th>
            </tr>
          </thead>
          <tbody>
            {items.length === 0 ? (
              <tr>
                <td className="px-3 py-6 text-muted-foreground" colSpan={7}>
                  Пока нет постов на проверку.
                </td>
              </tr>
            ) : (
              items.map((item) => (
                <FindingRow
                  key={item.id}
                  item={item}
                  selected={selectedSet}
                  onToggle={toggleOne}
                  canManage={canManage}
                  onHide={(id) => hideMutation.mutate([id])}
                  onDelete={(id) => {
                    setPendingDeleteId(id);
                    setConfirm('single');
                  }}
                />
              ))
            )}
          </tbody>
        </table>
      </div>

      <div className="flex flex-wrap items-center gap-2" data-testid="wall-audit-pagination">
        <Button
          type="button"
          variant="outline"
          data-testid="wall-audit-page-prev"
          disabled={page <= 0}
          onClick={() => setPage((current) => Math.max(0, current - 1))}
        >
          Назад
        </Button>
        <p className="text-sm text-muted-foreground" data-testid="wall-audit-page-indicator">
          Страница {page + 1} из {pageCount}
        </p>
        <Button
          type="button"
          variant="outline"
          data-testid="wall-audit-page-next"
          disabled={page + 1 >= pageCount}
          onClick={() => setPage((current) => current + 1)}
        >
          Вперёд
        </Button>
      </div>

      <ConfirmActionDialog
        open={confirm === 'single'}
        onOpenChange={(open) => {
          if (!open) {
            setConfirm(null);
            setPendingDeleteId(null);
          }
        }}
        title="Удалить пост"
        description="Пост будет удалён из ВКонтакте. Строка останется в таблице со статусом удаления. Восстановить запись невозможно."
        confirmLabel="Удалить из VK"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-confirm-delete-single"
        busy={deleteMutation.isPending}
        onConfirm={() => {
          if (pendingDeleteId) {
            deleteMutation.mutate({ ids: [pendingDeleteId] });
          }
        }}
      />
      <ConfirmActionDialog
        open={confirm === 'selected'}
        onOpenChange={(open) => setConfirm(open ? 'selected' : null)}
        title="Удалить выделенные посты"
        description={`Будет удалено постов: ${selected.length}. Посты будут удалены из ВКонтакте, а строки останутся в таблице со статусом удаления. Восстановить записи невозможно.`}
        confirmLabel="Удалить выделенные"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-confirm-delete-selected"
        busy={deleteMutation.isPending}
        onConfirm={() => deleteMutation.mutate({ ids: selected })}
      />
      <ConfirmActionDialog
        open={confirm === 'non-ads'}
        onOpenChange={(open) => setConfirm(open ? 'non-ads' : null)}
        title="Удалить все посты кроме рекламных"
        description="Рекламные посты с ERID останутся в списке. Остальные найденные посты будут удалены из ВКонтакте, а строки останутся в таблице со статусом удаления."
        confirmLabel="Удалить кроме рекламных"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-confirm-delete-non-ads"
        busy={deleteMutation.isPending}
        onConfirm={() =>
          deleteMutation.mutate({
            ids: selected.length > 0 ? selected : undefined,
            skipAds: true,
            allActive: selected.length === 0,
          })
        }
      />
      <ConfirmActionDialog
        open={confirm === 'clear'}
        onOpenChange={(open) => setConfirm(open ? 'clear' : null)}
        title="Очистить таблицу"
        description="Посты будут убраны только из этой таблицы и останутся во ВКонтакте. Рекламные посты останутся в таблице."
        confirmLabel="Очистить таблицу"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-confirm-clear-table"
        busy={clearMutation.isPending}
        onConfirm={() => clearMutation.mutate()}
      />
      <ConfirmActionDialog
        open={confirm === 'clear-results'}
        onOpenChange={(open) => setConfirm(open ? 'clear-results' : null)}
        title="Очистить все результаты"
        description="Список постов на проверку будет очищен. Посты во ВКонтакте останутся. Прогресс проверки групп сбросится, и следующий запуск проверит все группы заново."
        confirmLabel="Очистить результаты"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-confirm-clear-results"
        busy={clearResultsMutation.isPending}
        onConfirm={() => clearResultsMutation.mutate()}
      />
    </div>
  );
}

function FindingRow({
  item,
  selected,
  onToggle,
  canManage,
  onHide,
  onDelete,
}: {
  item: WallAuditFinding;
  selected: Set<string>;
  onToggle: (id: string) => void;
  canManage: boolean;
  onHide: (id: string) => void;
  onDelete: (id: string) => void;
}) {
  const id = item.id ?? '';
  const retryable = canRetryDelete(item);
  return (
    <tr className={isAdFinding(item) ? 'bg-amber-100/80' : undefined} data-testid={`wall-audit-finding-${id}`}>
      <td className="px-3 py-2">
        <input type="checkbox" checked={selected.has(id)} onChange={() => onToggle(id)} aria-label="Выбрать пост" />
      </td>
      <td className="px-3 py-2">
        <a className="text-primary underline" href={item.communityUrl} target="_blank" rel="noreferrer">
          {item.communityTitle || item.communityUrl}
        </a>
      </td>
      <td className="px-3 py-2">
        <a className="text-primary underline" href={item.postUrl} target="_blank" rel="noreferrer">
          Открыть пост
        </a>
        <p className="mt-1 max-w-md text-muted-foreground">{item.postText}</p>
      </td>
      <td className="px-3 py-2">
        <div className="flex flex-col gap-1">
          {item.triggerWord ? <span>{item.triggerWord}</span> : null}
          {isAdFinding(item) ? (
            <span className="inline-flex w-fit rounded-full bg-amber-200 px-2 py-0.5 text-xs font-medium text-amber-950">
              Реклама · ERID{item.erid ? ` ${item.erid}` : ''}
            </span>
          ) : null}
        </div>
      </td>
      <td className="px-3 py-2 whitespace-nowrap">{formatDate(item.postedAt)}</td>
      <td className="px-3 py-2">
        <DeleteStatusBadge item={item} />
      </td>
      <td className="px-3 py-2">
        {canManage ? (
          <div className="flex flex-col gap-1">
            {retryable ? (
              <Button
                type="button"
                variant="outline"
                data-testid={`wall-audit-delete-${id}`}
                onClick={() => onDelete(id)}
              >
                Удалить
              </Button>
            ) : null}
            {item.status !== 'deleted' && item.status !== 'delete_queued' && item.status !== 'deleting' ? (
              <Button type="button" variant="outline" onClick={() => onHide(id)}>
                Оставить и скрыть
              </Button>
            ) : null}
          </div>
        ) : null}
      </td>
    </tr>
  );
}

function DeleteStatusBadge({ item }: { item: WallAuditFinding }) {
  if (item.status === 'deleted') {
    return (
      <span
        className="inline-flex w-fit rounded-full bg-emerald-100 px-2 py-0.5 text-xs font-medium text-emerald-900"
        data-testid={`wall-audit-status-${item.id}`}
      >
        Пост удалён из ВК
      </span>
    );
  }
  if (item.status === 'delete_failed') {
    const code = item.deleteErrorCode != null ? `Код VK: ${item.deleteErrorCode}` : undefined;
    return (
      <div className="flex max-w-xs flex-col gap-1" title={code}>
        <span
          className="inline-flex w-fit rounded-full bg-red-100 px-2 py-0.5 text-xs font-medium text-red-900"
          data-testid={`wall-audit-status-${item.id}`}
        >
          Пост не удалён из ВК
        </span>
        {item.deleteErrorMessage ? (
          <span className="text-xs text-muted-foreground">{item.deleteErrorMessage}</span>
        ) : null}
        {item.deleteErrorCode != null ? (
          <span className="text-xs text-muted-foreground">Код VK: {item.deleteErrorCode}</span>
        ) : null}
      </div>
    );
  }
  if (item.status === 'delete_queued' || item.status === 'deleting') {
    return (
      <span
        className="inline-flex w-fit rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-800"
        data-testid={`wall-audit-status-${item.id}`}
      >
        Удаляем из ВК
      </span>
    );
  }
  return <span className="text-muted-foreground"> </span>;
}
