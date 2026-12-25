'use client';

import { Badge, EmptyState, Skeleton } from '@posts/ui';
import { Users } from 'lucide-react';

import { formatKopecks } from '@/features/billing/model/money';
import { useAdminUsers, useIsPlatformAdmin } from '@/features/admin/hooks/use-admin-queries';

const PLAN_LABELS: Record<string, string> = {
  free: 'Попробуй',
  start: 'Старт',
  pro: 'Про',
  agency: 'Агентство',
};

function formatDate(value: string | undefined): string {
  if (!value) {
    return 'Нет';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return 'Нет';
  }
  return new Intl.DateTimeFormat('ru-RU', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    timeZone: 'Europe/Moscow',
  }).format(date);
}

export function CabinetMembersPanel() {
  const { isPlatformAdmin, isLoading: meLoading } = useIsPlatformAdmin();
  const query = useAdminUsers({}, isPlatformAdmin);

  if (meLoading || !isPlatformAdmin) {
    return null;
  }

  return (
    <section className="space-y-3 rounded-lg border border-border p-4" data-testid="cabinet-members">
      <div>
        <h2 className="text-lg font-semibold text-foreground">Участники сервиса</h2>
        <p className="text-sm text-muted-foreground">
          Зарегистрированные аккаунты. Безлимитный доступ действует только у администраторов сервиса.
        </p>
      </div>
      {query.isLoading ? (
        <Skeleton className="h-32 w-full" />
      ) : query.isError ? (
        <EmptyState title="Не удалось загрузить участников" description="Повторите позже." />
      ) : !query.data?.items?.length ? (
        <EmptyState icon={<Users aria-hidden />} title="Пока нет участников" description="Список появится после регистраций." />
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[56rem] text-left text-sm">
            <thead className="border-b border-border text-muted-foreground">
              <tr>
                <th className="px-2 py-2 font-medium">Участник</th>
                <th className="px-2 py-2 font-medium">ID</th>
                <th className="px-2 py-2 font-medium">Регистрация</th>
                <th className="px-2 py-2 font-medium">Тариф</th>
                <th className="px-2 py-2 font-medium">Баланс</th>
                <th className="px-2 py-2 font-medium">Потрачено</th>
                <th className="px-2 py-2 font-medium">Пространства</th>
              </tr>
            </thead>
            <tbody>
              {query.data.items.map((user) => (
                <tr key={user.id} className="border-b border-border/70 last:border-0" data-testid={`cabinet-member-${user.id}`}>
                  <td className="px-2 py-2">
                    <div className="font-medium text-foreground">{user.name}</div>
                    <div className="text-xs text-muted-foreground">{user.email}</div>
                    {user.platformAdmin ? <Badge className="mt-1">Администратор</Badge> : null}
                  </td>
                  <td className="px-2 py-2 font-mono text-xs">{user.id}</td>
                  <td className="px-2 py-2">{formatDate(user.createdAt)}</td>
                  <td className="px-2 py-2">{user.planCode ? (PLAN_LABELS[user.planCode] ?? user.planCode) : 'Нет'}</td>
                  <td className="px-2 py-2">
                    {user.balanceKopecks == null ? 'Нет' : formatKopecks(user.balanceKopecks)}
                  </td>
                  <td className="px-2 py-2">{formatKopecks(user.spentKopecks ?? 0)}</td>
                  <td className="px-2 py-2">{user.ownedWorkspaceCount ?? user.workspaceCount ?? 0}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
