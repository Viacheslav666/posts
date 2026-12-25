export type SubscriptionStatusInput = {
  serviceAdmin?: boolean;
  billingStatus?: string | null;
  balanceKopecks?: number | null;
  priceDayKopecks?: number | null;
  daysRemaining?: number | null;
  today?: Date;
};

function pad(value: number): string {
  return String(value).padStart(2, '0');
}

export function formatRuDate(date: Date): string {
  return `${pad(date.getDate())}.${pad(date.getMonth() + 1)}.${date.getFullYear()}`;
}

/** Compact sidebar label. Never returns NaN or an empty date. */
export function formatSubscriptionStatus(input: SubscriptionStatusInput): string {
  if (input.serviceAdmin) {
    return 'Безлимит (админ)';
  }
  if (input.billingStatus === 'trial') {
    return 'Тестовый режим';
  }
  const price = input.priceDayKopecks ?? 0;
  const balance = input.balanceKopecks ?? 0;
  if (!Number.isFinite(price) || price <= 0) {
    return 'Бесплатный тариф';
  }
  if (!Number.isFinite(balance) || balance <= 0 || input.billingStatus === 'frozen') {
    return 'Подписка истекла';
  }
  let days = input.daysRemaining;
  if (days == null || !Number.isFinite(days) || days < 0) {
    days = Math.floor(balance / price);
  }
  if (!Number.isFinite(days) || days <= 0) {
    return 'Подписка истекла';
  }
  const today = input.today ?? new Date();
  const until = new Date(today.getFullYear(), today.getMonth(), today.getDate() + days);
  return `Подписка до ${formatRuDate(until)}`;
}
