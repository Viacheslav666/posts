import { describe, expect, it } from 'vitest';

import { formatSchedule, moduleTitle } from './modules';

describe('autopub module helpers', () => {
  it('returns Russian titles and daily schedule labels', () => {
    expect(moduleTitle('weather')).toBe('Погода');
    expect(
      formatSchedule({
        scheduleType: 'daily',
        scheduleTime: '09:00',
        intervalMinutes: null,
        scheduleTimezone: 'Europe/Moscow',
      }),
    ).toContain('09:00');
  });
});
