import type { Plan } from '@posts/api-client';
import { describe, expect, it } from 'vitest';

import { readPlanLimit } from './limits';

function planWithLimits(limits: Record<string, number | null>): Plan {
  return {
    id: 'plan-1',
    code: 'daily_1000',
    name: 'До 1000 групп',
    limits: limits as unknown as Plan['limits'],
  };
}

describe('readPlanLimit', () => {
  it('uses the group cap as the grabber cap', () => {
    const plan = planWithLimits({
      channels: 1000,
      grabber_rules: 100,
    });

    expect(readPlanLimit(plan, 'channels')).toBe(1000);
    expect(readPlanLimit(plan, 'grabber_rules')).toBe(1000);
  });

  it('follows a custom group cap', () => {
    const plan = planWithLimits({
      channels: 3000,
      grabber_rules: 100,
    });

    expect(readPlanLimit(plan, 'grabber_rules')).toBe(3000);
  });

  it('falls back to grabber_rules when the plan has no channel cap', () => {
    const plan = planWithLimits({
      grabber_rules: 5,
    });

    expect(readPlanLimit(plan, 'grabber_rules')).toBe(5);
  });
});
