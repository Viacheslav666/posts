'use client';

import type { GrabberRule } from '@posts/api-client';
import { Button } from '@posts/ui';
import { useTranslations } from 'next-intl';

import { rateLimitPauseMessage } from '../model/rate-limit-pause';

type RateLimitPauseBannerProps = {
  rule: GrabberRule;
  canManage: boolean;
  pending?: boolean;
  onResumeNow?: () => void;
};

export function RateLimitPauseBanner({
  rule,
  canManage,
  pending,
  onResumeNow,
}: RateLimitPauseBannerProps) {
  const t = useTranslations('grabber.rules');
  const message = rateLimitPauseMessage(rule.rateLimitPausedUntil, rule.rateLimitPauseReason);
  if (!message) {
    return null;
  }
  return (
    <div
      role="status"
      data-testid={`grabber-rate-limit-pause-${rule.id}`}
      className="flex flex-col gap-2 rounded-md border border-amber-300 bg-amber-50 px-3 py-2 text-sm text-amber-950 sm:flex-row sm:items-center sm:justify-between"
    >
      <p>{message}</p>
      {canManage && onResumeNow ? (
        <Button
          size="sm"
          variant="outline"
          disabled={pending}
          onClick={onResumeNow}
          data-testid={`grabber-rate-limit-resume-${rule.id}`}
        >
          {t('resumeNow')}
        </Button>
      ) : null}
    </div>
  );
}
