import { describe, expect, it } from 'vitest';

import { safeScheduleForecast } from './safe-schedule-forecast';

describe('safeScheduleForecast', () => {
  it('shows about 4 posts per day for 100 groups', () => {
    expect(safeScheduleForecast(100)).toBe(
      'Участвует групп: 100. До 400 постов в сутки на аккаунт. В среднем на группу: около 4 поста в сутки.',
    );
  });

  it('shows about 1 post every 2.5 days for 1000 groups', () => {
    expect(safeScheduleForecast(1000)).toBe(
      'Участвует групп: 1000. До 400 постов в сутки на аккаунт. В среднем на группу: около 1 поста раз в 2,5 дня.',
    );
  });

  it('asks to choose groups when none are selected', () => {
    expect(safeScheduleForecast(0)).toContain('Выберите группы');
  });

  it('never uses an em dash', () => {
    for (const n of [0, 1, 100, 400, 1000]) {
      expect(safeScheduleForecast(n)).not.toContain('\u2014');
    }
  });
});
