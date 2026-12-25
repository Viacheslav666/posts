export const ACCOUNT_TABS = [
  { id: 'payments', label: 'Платежи' },
  { id: 'plans', label: 'Тарифы' },
  { id: 'accounts', label: 'Аккаунты' },
  { id: 'settings', label: 'Настройки' },
  { id: 'partnership', label: 'Партнерство' },
  { id: 'activity', label: 'Активность' },
  { id: 'transactions', label: 'Транзакции' },
  { id: 'autopay', label: 'Автоплатежи' },
  { id: 'invoices', label: 'Счета' },
  { id: 'admin', label: 'Администрирование' },
] as const;

export type AccountTabId = (typeof ACCOUNT_TABS)[number]['id'];

export function parseAccountTab(raw: string | null | undefined, isAdmin: boolean): AccountTabId {
  if (raw === 'tariffs') {
    return 'plans';
  }
  const value = (raw ?? 'payments') as AccountTabId;
  if (value === 'admin' && !isAdmin) {
    return 'payments';
  }
  return ACCOUNT_TABS.some((tab) => tab.id === value) ? value : 'payments';
}

export function accountHref(workspaceId: string, tab: AccountTabId, section?: string): string {
  const params = new URLSearchParams({ tab });
  if (section) {
    params.set('section', section);
  }
  return `/app/${workspaceId}/account?${params.toString()}`;
}
