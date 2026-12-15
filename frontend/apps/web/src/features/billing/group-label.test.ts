import { expect, it } from 'vitest';

import { displayPlanName, groupCount } from './group-label';

it('uses Russian plural forms and keeps custom plan names intact', () => {
  expect([1, 2, 5, 11, 21].map(groupCount)).toEqual(['1 группа', '2 группы', '5 групп', '11 групп', '21 группа']);
  expect(displayPlanName('До 25 каналов')).toBe('До 25 групп');
  expect(displayPlanName('Команда')).toBe('Команда');
});
