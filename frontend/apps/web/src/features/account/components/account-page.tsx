'use client';

import { Button } from '@posts/ui';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';

import { AutopayForm } from '@/features/billing/components/autopay-form';
import { InvoicesPanel } from '@/features/billing/components/invoices-panel';
import { PlanPicker } from '@/features/billing/components/plan-picker';
import { TransactionsHistory } from '@/features/billing/components/transactions-history';
import { formatKopecks } from '@/features/billing/model/money';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';

import { getAccountActivity, getAccountOverview, getAccountPartnership } from '../api/account-api';
import { ACCOUNT_TABS, accountHref, parseAccountTab } from '../model/tabs';
import { AccountHeader } from './account-header';
import { AdminTab } from './admin-tab';
import { PaymentsTab } from './payments-tab';
import { SettingsTab } from './settings-tab';

type AccountPageProps = {
  workspaceId: string;
};

export function AccountPage({ workspaceId }: AccountPageProps) {
  const searchParams = useSearchParams();
  const { data: me } = useMe();
  const isAdmin = Boolean(me?.platformAdmin);
  const tab = parseAccountTab(searchParams.get('tab'), isAdmin);
  const section = searchParams.get('section');
  const queryClient = useQueryClient();
  const canManage = useCan('billing.manage', workspaceId);

  const overviewQuery = useQuery({
    queryKey: ['account', 'overview', workspaceId],
    queryFn: () => getAccountOverview(workspaceId),
  });
  const partnershipQuery = useQuery({
    queryKey: ['account', 'partnership'],
    queryFn: getAccountPartnership,
    enabled: tab === 'partnership',
  });
  const activityQuery = useQuery({
    queryKey: ['account', 'activity', workspaceId],
    queryFn: () => getAccountActivity(workspaceId),
    enabled: tab === 'activity',
  });

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ['account'] });
  };

  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="account-page">
      <AccountHeader overview={overviewQuery.data} />
      <nav className="flex flex-wrap gap-1" aria-label="Разделы личного кабинета" data-testid="account-tabs">
        {ACCOUNT_TABS.filter((item) => item.id !== 'admin' || isAdmin).map((item) => (
          <Link
            key={item.id}
            href={accountHref(workspaceId, item.id)}
            className={`rounded-md px-3 py-1.5 text-sm font-medium ${
              item.id === 'admin'
                ? tab === item.id
                  ? 'border border-primary/40 bg-primary/10 text-primary'
                  : 'border border-border text-foreground hover:bg-muted'
                : tab === item.id
                  ? 'bg-primary/10 text-primary'
                  : 'text-muted-foreground hover:bg-muted hover:text-foreground'
            }`}
            aria-current={tab === item.id ? 'page' : undefined}
            data-testid={`account-tab-${item.id}`}
          >
            {item.label}
          </Link>
        ))}
      </nav>

      {tab === 'payments' ? (
        <PaymentsTab workspaceId={workspaceId} overview={overviewQuery.data} onChanged={refresh} />
      ) : null}
      {tab === 'plans' ? (
        <div data-testid="account-tab-plans">
          <PlanPicker
            workspaceId={workspaceId}
            currentPlanCode={overviewQuery.data?.subscription?.planCode}
            canManage={canManage}
          />
        </div>
      ) : null}
      {tab === 'accounts' ? (
        <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-tab-accounts">
          <h2 className="text-lg font-semibold">Привязанные аккаунты</h2>
          {(overviewQuery.data?.identities ?? []).length === 0 ? (
            <p className="text-sm text-muted-foreground">Социальные профили пока не привязаны.</p>
          ) : (
            <ul className="space-y-2">
              {overviewQuery.data?.identities?.map((identity) => (
                <li key={`${identity.provider}-${identity.providerUserId}`} className="rounded-md border border-border px-3 py-2 text-sm">
                  {(identity.provider ?? '').toUpperCase()}: {identity.providerUserId}
                </li>
              ))}
            </ul>
          )}
        </section>
      ) : null}
      {tab === 'settings' ? <SettingsTab workspaceId={workspaceId} section={section} /> : null}
      {tab === 'partnership' ? (
        <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-tab-partnership">
          <h2 className="text-lg font-semibold">Партнерство</h2>
          <p className="text-sm">
            Реферальная ссылка:{' '}
            <span data-testid="account-referral-url">{partnershipQuery.data?.referralUrl ?? overviewQuery.data?.referralUrl}</span>
          </p>
          <p className="text-sm">Код: {partnershipQuery.data?.referralCode ?? overviewQuery.data?.referralCode}</p>
          <p className="text-sm">Приглашено: {partnershipQuery.data?.invitedCount ?? 0}</p>
          <p className="text-sm">Начислено: {formatKopecks(partnershipQuery.data?.earnedKopecks ?? 0)}</p>
        </section>
      ) : null}
      {tab === 'activity' ? (
        <section className="space-y-3 rounded-xl border border-border p-4" data-testid="account-tab-activity">
          <h2 className="text-lg font-semibold">Активность</h2>
          <ul className="space-y-2 text-sm">
            {(activityQuery.data?.items ?? []).map((item) => (
              <li key={item.id} className="rounded-md border border-border px-3 py-2">
                <div className="font-medium">{item.detail || item.action}</div>
                <div className="text-muted-foreground">
                  {item.createdAt ? new Date(item.createdAt).toLocaleString('ru-RU') : ''}
                  {item.ip ? ` · ${item.ip}` : ''}
                </div>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {tab === 'transactions' ? (
        <div data-testid="account-tab-transactions">
          <TransactionsHistory workspaceId={workspaceId} />
        </div>
      ) : null}
      {tab === 'autopay' ? (
        <div data-testid="account-tab-autopay">
          <AutopayForm workspaceId={workspaceId} canManage={canManage} />
        </div>
      ) : null}
      {tab === 'invoices' ? (
        <div data-testid="account-tab-invoices">
          <InvoicesPanel workspaceId={workspaceId} canManage={canManage} />
        </div>
      ) : null}
      {tab === 'admin' && isAdmin ? <AdminTab /> : null}
      {overviewQuery.isError ? (
        <p className="text-sm text-destructive">Не удалось загрузить личный кабинет.</p>
      ) : null}
      <Button asChild variant="ghost" className="self-start">
        <Link href={`/app/${workspaceId}`}>На главную</Link>
      </Button>
    </div>
  );
}
