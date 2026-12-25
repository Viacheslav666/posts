import { describe, expect, it } from 'vitest';

import { formatLocalPauseStamp, isRateLimitPaused, rateLimitPauseMessage } from './rate-limit-pause';

describe('rate-limit-pause', () => {
  it('formats the pause stamp without an em dash', () => {
    const stamp = formatLocalPauseStamp('2026-12-25T15:10:00.000Z');
    expect(stamp).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/);
    expect(stamp).not.toContain('—');
  });

  it('builds the Russian banner from the deadline', () => {
    const until = new Date(Date.now() + 60 * 60 * 1000).toISOString();
    const message = rateLimitPauseMessage(
      until,
      'Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 18:10',
    );
    expect(message).toContain('Приостановлено из-за ошибки VK API #29 «Rate limit reached» до ');
    expect(message).toContain(formatLocalPauseStamp(until));
    expect(message).not.toContain('—');
  });

  it('hides an expired pause', () => {
    expect(isRateLimitPaused(new Date(Date.now() - 1000).toISOString())).toBe(false);
    expect(rateLimitPauseMessage(new Date(Date.now() - 1000).toISOString(), 'x')).toBeNull();
  });
});
