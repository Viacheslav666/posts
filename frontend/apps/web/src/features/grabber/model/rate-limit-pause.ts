const LABELS: Record<string, string> = {
  '29': 'Rate limit reached',
  '9': 'Flood control',
  '6': 'Too many requests per second',
};

function pad(value: number): string {
  return String(value).padStart(2, '0');
}

/** Formats a cooldown deadline in the browser local timezone as YYYY-MM-DD HH:MM. */
export function formatLocalPauseStamp(untilIso: string): string {
  const date = new Date(untilIso);
  if (Number.isNaN(date.getTime())) {
    return untilIso;
  }
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

export function isRateLimitPaused(untilIso: string | null | undefined, now = Date.now()): boolean {
  if (!untilIso) {
    return false;
  }
  const until = Date.parse(untilIso);
  return Number.isFinite(until) && until > now;
}

export function rateLimitPauseMessage(
  untilIso: string | null | undefined,
  reason?: string | null,
): string | null {
  if (!isRateLimitPaused(untilIso) || !untilIso) {
    return null;
  }
  const code = reason?.match(/#(\d+)/)?.[1] ?? '29';
  const label = LABELS[code] ?? 'Rate limit reached';
  return `Приостановлено из-за ошибки VK API #${code} «${label}» до ${formatLocalPauseStamp(untilIso)}`;
}
