import { screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '@/test/render';

import { RateLimitPauseBanner } from './rate-limit-pause-banner';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

describe('RateLimitPauseBanner', () => {
  it('shows the Russian pause message and resume button', () => {
    const until = new Date(Date.now() + 60 * 60 * 1000).toISOString();
    renderWithProviders(
      <RateLimitPauseBanner
        rule={{
          id: 'rule-1',
          rateLimitPausedUntil: until,
          rateLimitPauseReason:
            'Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 18:10',
        }}
        canManage
        onResumeNow={() => undefined}
      />,
    );

    expect(screen.getByTestId('grabber-rate-limit-pause-rule-1')).toHaveTextContent(
      'Приостановлено из-за ошибки VK API #29 «Rate limit reached» до ',
    );
    expect(screen.getByTestId('grabber-rate-limit-resume-rule-1')).toHaveTextContent(
      'Возобновить сейчас',
    );
    expect(screen.getByTestId('grabber-rate-limit-pause-rule-1').textContent).not.toContain('—');
  });
});
