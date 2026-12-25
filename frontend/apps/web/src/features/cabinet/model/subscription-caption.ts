import type { Wallet } from '@posts/api-client';

const MOSCOW = 'Europe/Moscow';

export function subscriptionCaption(wallet: Wallet | undefined): string | null {
  if (!wallet) {
    return null;
  }
  if (wallet.unlimitedAccess) {
    return 'Безлимитный доступ';
  }
  if (wallet.testMode || wallet.billingStatus === 'trial') {
    return 'Тестовый режим';
  }
  if (wallet.validUntil) {
    const date = new Date(wallet.validUntil);
    if (!Number.isNaN(date.getTime())) {
      const formatted = new Intl.DateTimeFormat('ru-RU', {
        day: 'numeric',
        month: 'long',
        year: 'numeric',
        timeZone: MOSCOW,
      }).format(date);
      return `Подписка до ${formatted}`;
    }
  }
  if (wallet.daysRemaining != null && wallet.daysRemaining > 0) {
    return `Подписка ещё на ${wallet.daysRemaining} дн.`;
  }
  if (wallet.billingStatus === 'frozen') {
    return 'Подписка приостановлена';
  }
  return 'Тариф без срока';
}
