'use client';

import type { WallAuditGroup, WallAuditGroupCandidate, WallAuditStartRequest } from '@posts/api-client';
import { Button, ConfirmActionDialog, Input } from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';

import { queryKeys } from '@/shared/api-client';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  excludeWallAuditGroups,
  includeWallAuditGroups,
  listWallAuditGroups,
  resetWallAuditGroupProgress,
  startWallAudit,
} from '../api/wall-audit-api';

const PAGE_SIZES = [25, 50, 100] as const;

function formatCheckedUntil(value: string | undefined): string {
  if (!value) {
    return 'ещё не проверялась';
  }
  const [year, month, day] = value.split('-');
  if (!year || !month || !day) {
    return value;
  }
  return `${day}.${month}.${year}`;
}

function statusLabel(status: string | undefined): string {
  if (status === 'checked') return 'Проверено';
  if (status === 'scanning') return 'Проверяется';
  return 'Не проверено';
}

function statusClass(status: string | undefined): string {
  if (status === 'checked') return 'bg-emerald-100 text-emerald-900';
  if (status === 'scanning') return 'bg-sky-100 text-sky-900';
  return 'bg-muted text-muted-foreground';
}

export function WallAuditGroupsTable({
  workspaceId,
  canManage,
  running,
  settingsBody,
}: {
  workspaceId: string;
  canManage: boolean;
  running: boolean;
  settingsBody: WallAuditStartRequest;
}) {
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(true);
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState<'all' | 'checked' | 'unchecked'>('all');
  const [pageSize, setPageSize] = useState<(typeof PAGE_SIZES)[number]>(25);
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<string[]>([]);
  const [confirm, setConfirm] = useState<'remove' | 'reset' | null>(null);
  const [adding, setAdding] = useState(false);
  const [addSelected, setAddSelected] = useState<string[]>([]);
  const offset = page * pageSize;

  const groupsQuery = useQuery({
    queryKey: queryKeys.tools.wallAuditGroups(workspaceId, { q: query, status, limit: pageSize, offset }),
    queryFn: () => listWallAuditGroups(workspaceId, { q: query, status, limit: pageSize, offset }),
    refetchInterval: 2000,
    placeholderData: (previous) => previous,
  });
  const items = groupsQuery.data?.items ?? [];
  const total = groupsQuery.data?.total ?? 0;
  const uncheckedIds = groupsQuery.data?.uncheckedChannelIds ?? [];
  const available = groupsQuery.data?.available ?? [];
  const pageCount = Math.max(1, Math.ceil(total / pageSize) || 1);
  const selectedSet = useMemo(() => new Set(selected), [selected]);
  const allPageSelected = items.length > 0 && items.every((item) => item.channelId && selectedSet.has(item.channelId));

  useEffect(() => {
    setPage(0);
  }, [query, status, pageSize]);

  useEffect(() => {
    if (!groupsQuery.data || groupsQuery.isPlaceholderData) {
      return;
    }
    if (page > 0 && page >= pageCount) {
      setPage(pageCount - 1);
    }
  }, [groupsQuery.data, groupsQuery.isPlaceholderData, page, pageCount]);

  const invalidate = () => queryClient.invalidateQueries({ queryKey: queryKeys.tools.all(workspaceId) });
  const startMutation = useMutation({
    mutationFn: () => startWallAudit(workspaceId, { ...settingsBody, scanChannelIds: selected }),
    onSuccess: invalidate,
  });
  const excludeMutation = useMutation({
    mutationFn: () => excludeWallAuditGroups(workspaceId, { channelIds: selected }),
    onSuccess: () => {
      setConfirm(null);
      setSelected([]);
      invalidate();
    },
  });
  const includeMutation = useMutation({
    mutationFn: () => includeWallAuditGroups(workspaceId, { channelIds: addSelected }),
    onSuccess: () => {
      setAdding(false);
      setAddSelected([]);
      invalidate();
    },
  });
  const resetMutation = useMutation({
    mutationFn: () => resetWallAuditGroupProgress(workspaceId, { confirm: true }),
    onSuccess: () => {
      setConfirm(null);
      invalidate();
    },
  });

  const toggleOne = (id: string) => {
    setSelected((current) => (current.includes(id) ? current.filter((item) => item !== id) : [...current, id]));
  };

  return (
    <section className="space-y-4 rounded-lg border border-border p-4" data-testid="wall-audit-groups">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <button
          type="button"
          className="text-left text-lg font-semibold"
          data-testid="wall-audit-groups-toggle"
          onClick={() => setOpen((current) => !current)}
        >
          Группы для проверки
        </button>
        <p className="text-sm text-muted-foreground" data-testid="wall-audit-groups-total">
          Всего: {total}
        </p>
      </div>
      {open ? (
        <>
          <div className="flex flex-wrap items-end gap-3">
            <label className="space-y-1 text-sm">
              <span className="font-medium">Поиск по названию</span>
              <Input
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                placeholder="Название сообщества"
                data-testid="wall-audit-groups-search"
              />
            </label>
            <label className="space-y-1 text-sm">
              <span className="font-medium">Статус</span>
              <select
                className="h-10 rounded-md border border-border bg-background px-3"
                value={status}
                onChange={(event) => setStatus(event.target.value as 'all' | 'checked' | 'unchecked')}
                data-testid="wall-audit-groups-filter"
              >
                <option value="all">Все</option>
                <option value="checked">Проверенные</option>
                <option value="unchecked">Не проверенные</option>
              </select>
            </label>
            <label className="space-y-1 text-sm">
              <span className="font-medium">На странице</span>
              <select
                className="h-10 rounded-md border border-border bg-background px-3"
                value={pageSize}
                onChange={(event) => setPageSize(Number(event.target.value) as (typeof PAGE_SIZES)[number])}
                data-testid="wall-audit-groups-page-size"
              >
                {PAGE_SIZES.map((size) => (
                  <option key={size} value={size}>
                    {size}
                  </option>
                ))}
              </select>
            </label>
          </div>

          {canManage ? (
            <div className="flex flex-wrap gap-2" data-testid="wall-audit-groups-actions">
              <Button
                type="button"
                variant="outline"
                data-testid="wall-audit-groups-select-unchecked"
                disabled={uncheckedIds.length === 0}
                onClick={() => setSelected(uncheckedIds)}
              >
                Выбрать все непроверенные группы
              </Button>
              <Button
                type="button"
                data-testid="wall-audit-groups-start"
                disabled={selected.length === 0 || running || startMutation.isPending}
                onClick={() => startMutation.mutate()}
              >
                Запустить проверку{selected.length > 0 ? ` (${selected.length})` : ''}
              </Button>
              <Button
                type="button"
                variant="outline"
                data-testid="wall-audit-groups-remove"
                disabled={selected.length === 0 || running}
                onClick={() => setConfirm('remove')}
              >
                Удалить выбранные группы из таблицы
              </Button>
              <Button
                type="button"
                variant="outline"
                data-testid="wall-audit-groups-add"
                disabled={running || available.length === 0}
                onClick={() => setAdding(true)}
              >
                Добавить группы
              </Button>
              <Button
                type="button"
                variant="outline"
                data-testid="wall-audit-groups-reset"
                disabled={running || resetMutation.isPending}
                onClick={() => setConfirm('reset')}
              >
                Очистить данные о проверках
              </Button>
            </div>
          ) : null}

          {groupsQuery.error || startMutation.error || excludeMutation.error || includeMutation.error || resetMutation.error ? (
            <p className="text-sm text-destructive">
              {getErrorMessage(
                groupsQuery.error ??
                  startMutation.error ??
                  excludeMutation.error ??
                  includeMutation.error ??
                  resetMutation.error,
              )}
            </p>
          ) : null}

          <div className="overflow-x-auto rounded-lg border border-border">
            <table className="min-w-full text-sm">
              <thead className="bg-muted/50 text-left">
                <tr>
                  <th className="px-3 py-2">
                    <input
                      type="checkbox"
                      checked={allPageSelected}
                      onChange={() => {
                        if (allPageSelected) {
                          setSelected((current) =>
                            current.filter((id) => !items.some((item) => item.channelId === id)),
                          );
                          return;
                        }
                        setSelected((current) =>
                          Array.from(
                            new Set([...current, ...items.map((item) => item.channelId ?? '').filter(Boolean)]),
                          ),
                        );
                      }}
                      aria-label="Выбрать группы на странице"
                      data-testid="wall-audit-groups-select-page"
                    />
                  </th>
                  <th className="px-3 py-2">Сообщество</th>
                  <th className="px-3 py-2">Проверено до</th>
                  <th className="px-3 py-2">Статус</th>
                </tr>
              </thead>
              <tbody>
                {items.length === 0 ? (
                  <tr>
                    <td className="px-3 py-6 text-muted-foreground" colSpan={4}>
                      Нет групп для проверки.
                    </td>
                  </tr>
                ) : (
                  items.map((item) => <GroupRow key={item.channelId} item={item} selected={selectedSet} onToggle={toggleOne} />)
                )}
              </tbody>
            </table>
          </div>

          <div className="flex flex-wrap items-center gap-2" data-testid="wall-audit-groups-pagination">
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-groups-page-prev"
              disabled={page <= 0}
              onClick={() => setPage((current) => Math.max(0, current - 1))}
            >
              Назад
            </Button>
            <p className="text-sm text-muted-foreground" data-testid="wall-audit-groups-page-indicator">
              Страница {page + 1} из {pageCount}
            </p>
            <Button
              type="button"
              variant="outline"
              data-testid="wall-audit-groups-page-next"
              disabled={page + 1 >= pageCount}
              onClick={() => setPage((current) => current + 1)}
            >
              Вперёд
            </Button>
          </div>
        </>
      ) : null}

      {adding ? (
        <AddGroupsDialog
          available={available}
          selected={addSelected}
          busy={includeMutation.isPending}
          onToggle={(id) =>
            setAddSelected((current) => (current.includes(id) ? current.filter((item) => item !== id) : [...current, id]))
          }
          onCancel={() => {
            setAdding(false);
            setAddSelected([]);
          }}
          onConfirm={() => includeMutation.mutate()}
        />
      ) : null}

      <ConfirmActionDialog
        open={confirm === 'remove'}
        onOpenChange={(next) => setConfirm(next ? 'remove' : null)}
        title="Удалить выбранные группы из таблицы"
        description="Группы пропадут только из списка проверки робота. Подключение сообществ VK в кабинете сохранится."
        confirmLabel="Удалить из таблицы"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-groups-confirm-remove"
        busy={excludeMutation.isPending}
        onConfirm={() => excludeMutation.mutate()}
      />
      <ConfirmActionDialog
        open={confirm === 'reset'}
        onOpenChange={(next) => setConfirm(next ? 'reset' : null)}
        title="Очистить данные о проверках"
        description="Даты «Проверено до» и статусы всех групп вернутся к «Не проверено». Следующий запуск проверит стены заново."
        confirmLabel="Очистить данные"
        cancelLabel="Отмена"
        confirmTestId="wall-audit-groups-confirm-reset"
        busy={resetMutation.isPending}
        onConfirm={() => resetMutation.mutate()}
      />
    </section>
  );
}

function GroupRow({
  item,
  selected,
  onToggle,
}: {
  item: WallAuditGroup;
  selected: Set<string>;
  onToggle: (id: string) => void;
}) {
  const id = item.channelId ?? '';
  return (
    <tr data-testid={`wall-audit-group-${id}`}>
      <td className="px-3 py-2">
        <input type="checkbox" checked={selected.has(id)} onChange={() => onToggle(id)} aria-label="Выбрать группу" />
      </td>
      <td className="px-3 py-2">
        <a className="text-primary underline" href={item.url} target="_blank" rel="noreferrer">
          {item.title || item.url}
        </a>
      </td>
      <td className="px-3 py-2 whitespace-nowrap">{formatCheckedUntil(item.checkedUntil)}</td>
      <td className="px-3 py-2">
        <span className={`inline-flex rounded-full px-2 py-0.5 text-xs font-medium ${statusClass(item.status)}`}>
          {statusLabel(item.status)}
        </span>
      </td>
    </tr>
  );
}

function AddGroupsDialog({
  available,
  selected,
  busy,
  onToggle,
  onCancel,
  onConfirm,
}: {
  available: WallAuditGroupCandidate[];
  selected: string[];
  busy: boolean;
  onToggle: (id: string) => void;
  onCancel: () => void;
  onConfirm: () => void;
}) {
  return (
    <div className="space-y-3 rounded-lg border border-border p-3" data-testid="wall-audit-groups-add-dialog">
      <p className="font-medium">Добавить группы</p>
      <div className="max-h-48 space-y-1 overflow-auto">
        {available.map((item) => {
          const id = item.channelId ?? '';
          return (
            <label key={id} className="flex items-center gap-2 text-sm">
              <input type="checkbox" checked={selected.includes(id)} onChange={() => onToggle(id)} />
              <span>{item.title || item.url}</span>
            </label>
          );
        })}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" onClick={onCancel}>
          Отмена
        </Button>
        <Button
          type="button"
          data-testid="wall-audit-groups-confirm-add"
          disabled={selected.length === 0 || busy}
          onClick={onConfirm}
        >
          Добавить выбранные
        </Button>
      </div>
    </div>
  );
}
