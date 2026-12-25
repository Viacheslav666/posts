import { describe, expect, it } from 'vitest';

import { formatSubscriptionStatus } from './subscription-status';

describe('formatSubscriptionStatus', () => {
  const today = new Date(2026, 11, 25);

  it('shows admin unlimited access', () => {
    expect(formatSubscriptionStatus({ serviceAdmin: true, billingStatus: 'frozen', balanceKopecks: 0 })).toBe(
      'Безлимит (админ)',
    );
  });

  it('shows trial', () => {
    expect(formatSubscriptionStatus({ billingStatus: 'trial' })).toBe('Тестовый режим');
  });

  it('computes paid-until date from daily price and balance', () => {
    expect(
      formatSubscriptionStatus({
        billingStatus: 'active',
        balanceKopecks: 5400,
        priceDayKopecks: 2700,
        daysRemaining: 2,
        today,
      }),
    ).toBe('Подписка до 27.12.2026');
  });

  it('handles zero balance and free plan without NaN', () => {
    expect(
      formatSubscriptionStatus({
        billingStatus: 'active',
        balanceKopecks: 0,
        priceDayKopecks: 2700,
        daysRemaining: 0,
        today,
      }),
    ).toBe('Подписка истекла');
    expect(formatSubscriptionStatus({ billingStatus: 'active', balanceKopecks: 0, priceDayKopecks: 0 })).toBe(
      'Бесплатный тариф',
    );
    expect(formatSubscriptionStatus({ priceDayKopecks: Number.NaN, balanceKopecks: Number.NaN })).not.toContain('NaN');
  });
});
