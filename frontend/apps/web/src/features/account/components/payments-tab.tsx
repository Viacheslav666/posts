'use client';

import { Button, Input, toast } from '@posts/ui';
import Link from 'next/link';
import { useState } from 'react';

import { TopupForm } from '@/features/billing/components/topup-form';
import { planDisplayName } from '@/features/billing/group-label';
import { formatKopecks } from '@/features/billing/model/money';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import { applyPromoCode, setPaidAccess, type AccountOverview } from '../api/account-api';
import { accountHref } from '../model/tabs';

type PaymentsTabProps = {
  workspaceId: string;
  overview?: AccountOverview;
  onChanged: () => void;
};

export function PaymentsTab({ workspaceId, overview, onChanged }: PaymentsTabProps) {
  const canManage = useCan('billing.manage', workspaceId);
  const subscription = overview?.subscription;
  const [promo, setPromo] = useState('');
  const [busy, setBusy] = useState(false);

  const togglePaidAccess = async () => {
    if (!canManage) {
      return;
    }
    setBusy(true);
    try {
      await setPaidAccess(workspaceId, !(subscription?.paidAccessEnabled ?? true));
      onChanged();
      toast({ title: subscription?.paidAccessEnabled ? 'Платный доступ отключён' : 'Платный доступ включён' });
    } catch (error) {
      toast({ title: getErrorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const confirmPromo = async () => {
    if (!promo.trim()) {
      return;
    }
    setBusy(true);
    try {
      await applyPromoCode(workspaceId, promo.trim());
      setPromo('');
      onChanged();
      toast({ title: 'Промокод применён' });
    } catch (error) {
      toast({ title: getErrorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-4" data-testid="account-tab-payments">
      <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-paid-access">
        <h2 className="text-lg font-semibold">Платный доступ</h2>
        <dl className="grid gap-2 text-sm sm:grid-cols-2">
          <div>
            <dt className="text-muted-foreground">Текущий тариф</dt>
            <dd className="font-medium" data-testid="account-plan-name">
              {planDisplayName(subscription?.planCode, subscription?.planName)}
            </dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Суточная стоимость</dt>
            <dd className="font-medium">
              {(subscription?.priceDayKopecks ?? 0) > 0
                ? `${formatKopecks(subscription?.priceDayKopecks ?? 0)} / сутки`
                : 'Бесплатно'}
            </dd>
          </div>
        </dl>
        <div className="flex flex-wrap gap-2">
          <Button asChild variant="outline">
            <Link href={accountHref(workspaceId, 'plans')}>Изменить</Link>
          </Button>
          {canManage ? (
            <Button type="button" variant="outline" disabled={busy} onClick={() => void togglePaidAccess()}>
              {subscription?.paidAccessEnabled === false ? 'Включить платный доступ' : 'Отключить платный доступ'}
            </Button>
          ) : null}
        </div>
      </section>

      <section className="space-y-2 rounded-xl border border-border p-4" data-testid="account-service-notifications">
        <h2 className="text-lg font-semibold">Уведомления сервиса</h2>
        <p className="text-sm text-muted-foreground">
          Письма и сообщения о балансе, публикациях и событиях кабинета настраиваются во вкладке Настройки.
        </p>
        <Button asChild variant="outline" size="sm">
          <Link href={accountHref(workspaceId, 'settings', 'notifications')}>Открыть уведомления</Link>
        </Button>
      </section>

      <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-yookassa">
        <h2 className="text-lg font-semibold">Прием платежей</h2>
        <p className="text-sm text-muted-foreground">Пополнение баланса проходит через ЮKassa.</p>
        <TopupForm workspaceId={workspaceId} canManage={canManage} submitLabel="Оплатить" />
      </section>

      <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-today">
        <h2 className="text-lg font-semibold">На текущий день</h2>
        <dl className="grid gap-2 text-sm sm:grid-cols-2">
          <div>
            <dt className="text-muted-foreground">Баланс</dt>
            <dd className="font-medium" data-testid="account-balance">
              {formatKopecks(subscription?.balanceKopecks ?? 0)}
            </dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Последнее списание</dt>
            <dd className="font-medium">
              {subscription?.lastChargeKopecks != null
                ? formatKopecks(subscription.lastChargeKopecks)
                : 'Списаний ещё не было'}
            </dd>
          </div>
        </dl>
        {canManage ? (
          <div className="flex flex-wrap gap-2">
            <Input
              value={promo}
              onChange={(event) => setPromo(event.target.value)}
              placeholder="Введите промокод"
              data-testid="account-promo-input"
            />
            <Button type="button" disabled={busy} onClick={() => void confirmPromo()} data-testid="account-promo-submit">
              Подтвердить
            </Button>
          </div>
        ) : null}
      </section>
    </div>
  );
}
