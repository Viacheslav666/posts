import { expect, it } from 'vitest';

import { displayPlanName, groupCount, planDisplayName } from './group-label';

it('uses Russian plural forms and keeps custom plan names intact', () => {
  expect([1, 2, 5, 11, 21].map(groupCount)).toEqual(['1 группа', '2 группы', '5 групп', '11 групп', '21 группа']);
  expect(displayPlanName('До 25 каналов')).toBe('До 25 групп');
  expect(displayPlanName('Команда')).toBe('Команда');
});

it('maps tariff codes to readable Russian names', () => {
  expect(planDisplayName('daily_12')).toBe('До 12 групп');
  expect(planDisplayName('daily_1000')).toBe('До 1000 групп');
  expect(planDisplayName('daily_12', 'До 12 каналов')).toBe('До 12 групп');
  expect(planDisplayName('free')).toBe('Попробуй');
  expect(planDisplayName('pro', 'Про')).toBe('Про');
  expect(planDisplayName(undefined, 'До 6 каналов')).toBe('До 6 групп');
});
