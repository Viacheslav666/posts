'use client';

import { Button, Input } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';

import { formatKopecks } from '@/features/billing/model/money';

import { listAdminMembers } from '../api/account-api';

const STATUS_LABEL: Record<string, string> = {
  admin: 'Админ',
  trial: 'Тестовый режим',
  paid: 'Активен',
  active: 'Активен',
  expired: 'Истёк',
};

export function AdminTab() {
  const [q, setQ] = useState('');
  const [sort, setSort] = useState('registeredAt');
  const [order, setOrder] = useState<'asc' | 'desc'>('desc');
  const query = useQuery({
    queryKey: ['account', 'admin-members', q, sort, order],
    queryFn: () => listAdminMembers({ q, sort, order }),
  });

  const rows = query.data?.items ?? [];
  const kpi = query.data?.kpi;
  const sortedHint = useMemo(() => `${sort}:${order}`, [sort, order]);

  const toggleSort = (next: string) => {
    if (sort === next) {
      setOrder((value) => (value === 'asc' ? 'desc' : 'asc'));
      return;
    }
    setSort(next);
    setOrder('desc');
  };

  return (
    <div className="space-y-4" data-testid="account-tab-admin">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <Kpi title="Всего пользователей" value={String(kpi?.totalUsers ?? 0)} testId="admin-kpi-total" />
        <Kpi title="Активных" value={String(kpi?.activeUsers ?? 0)} testId="admin-kpi-active" />
        <Kpi title="На платных тарифах" value={String(kpi?.paidUsers ?? 0)} testId="admin-kpi-paid" />
        <Kpi title="Общая выручка" value={formatKopecks(kpi?.revenueKopecks ?? 0)} testId="admin-kpi-revenue" />
      </div>
      <Input
        value={q}
        onChange={(event) => setQ(event.target.value)}
        placeholder="Поиск по ID, имени, email или VKID"
        data-testid="admin-members-search"
      />
      <p className="sr-only">{sortedHint}</p>
      <div className="overflow-x-auto rounded-xl border border-border">
        <table className="min-w-full text-left text-sm" data-testid="admin-members-table">
          <thead className="bg-muted/50">
            <tr>
              <Th label="ID кабинета" onClick={() => toggleSort('cabinetId')} />
              <Th label="Имя / Email" onClick={() => toggleSort('name')} />
              <Th label="Дата регистрации" onClick={() => toggleSort('registeredAt')} />
              <th className="px-3 py-2 font-medium">Тариф / статус</th>
              <Th label="Баланс" onClick={() => toggleSort('balance')} />
              <Th label="Потрачено" onClick={() => toggleSort('spent')} />
              <Th label="Сообщества" onClick={() => toggleSort('channels')} />
              <Th label="Последняя активность" onClick={() => toggleSort('lastActivity')} />
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.userId} className="border-t border-border">
                <td className="px-3 py-2">
                  {row.cabinetId ?? row.userId}
                  {row.vkId ? <div className="text-xs text-muted-foreground">VKID: {row.vkId}</div> : null}
                </td>
                <td className="px-3 py-2">
                  <div>{row.name}</div>
                  <div className="text-xs text-muted-foreground">{row.email}</div>
                </td>
                <td className="px-3 py-2">{formatDate(row.registeredAt)}</td>
                <td className="px-3 py-2">
                  {row.planCode} / {STATUS_LABEL[row.status ?? ''] ?? row.status}
                </td>
                <td className="px-3 py-2">{formatKopecks(row.balanceKopecks ?? 0)}</td>
                <td className="px-3 py-2">{formatKopecks(row.spentKopecks ?? 0)}</td>
                <td className="px-3 py-2">{row.channelCount ?? 0}</td>
                <td className="px-3 py-2">{formatDate(row.lastActivityAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

function Kpi({ title, value, testId }: { title: string; value: string; testId: string }) {
  return (
    <div className="rounded-xl border border-border p-4" data-testid={testId}>
      <p className="text-sm text-muted-foreground">{title}</p>
      <p className="mt-1 text-2xl font-semibold">{value}</p>
    </div>
  );
}

function Th({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <th className="px-3 py-2 font-medium">
      <Button type="button" variant="ghost" size="sm" className="h-auto px-0" onClick={onClick}>
        {label}
      </Button>
    </th>
  );
}

function formatDate(value?: string | null): string {
  if (!value) {
    return 'нет данных';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return 'нет данных';
  }
  return new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short' }).format(date);
}
