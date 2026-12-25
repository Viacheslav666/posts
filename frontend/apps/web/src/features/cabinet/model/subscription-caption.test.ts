import { describe, expect, it } from 'vitest';

import type { Wallet } from '@posts/api-client';

import { subscriptionCaption } from './subscription-caption';

function wallet(patch: Partial<Wallet>): Wallet {
  return {
    workspaceId: 'ws',
    balanceKopecks: 0,
    bonusBalanceKopecks: 0,
    refundableKopecks: 0,
    priceDayKopecks: 2700,
    planCode: 'daily_25',
    billingStatus: 'active',
    ...patch,
  };
}

describe('subscriptionCaption', () => {
  it('shows test mode before a paid date', () => {
    expect(
      subscriptionCaption(
        wallet({
          testMode: true,
          validUntil: '2026-12-31T00:00:00Z',
        }),
      ),
    ).toBe('Тестовый режим');
  });

  it('shows unlimited access for a service administrator', () => {
    expect(subscriptionCaption(wallet({ unlimitedAccess: true, testMode: true }))).toBe('Безлимитный доступ');
  });

  it('formats the paid-until date in Moscow time', () => {
    expect(
      subscriptionCaption(
        wallet({
          testMode: false,
          billingStatus: 'active',
          validUntil: '2026-12-31T21:00:00Z',
        }),
      ),
    ).toBe('Подписка до 1 января 2027 г.');
  });
});
