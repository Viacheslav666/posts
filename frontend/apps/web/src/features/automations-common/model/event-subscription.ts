import type { EventSubscriptionResponse } from '@posts/api-client';

/** Backend statuses from BE-32 `channel_event_subscriptions.status`. */
export type EventSubscriptionStatus =
  | 'active'
  | 'pending'
  | 'failed'
  | 'degraded'
  | 'disabled'
  | 'not_configured'
  | 'unknown';

export type EventSubscriptionUiStatus =
  | 'connected'
  | 'pending'
  | 'failed'
  | 'disabled'
  | 'not_configured'
  | 'unknown';

const KNOWN: EventSubscriptionStatus[] = [
  'active',
  'pending',
  'failed',
  'degraded',
  'disabled',
  'not_configured',
];

export function normalizeEventSubscriptionStatus(
  status: string | undefined | null,
): EventSubscriptionStatus {
  if (!status) {
    return 'unknown';
  }
  const normalized = status.trim().toLowerCase();
  if ((KNOWN as string[]).includes(normalized)) {
    return normalized as EventSubscriptionStatus;
  }
  return 'unknown';
}

export function toEventSubscriptionUiStatus(
  status: string | undefined | null,
): EventSubscriptionUiStatus {
  switch (normalizeEventSubscriptionStatus(status)) {
    case 'active':
      return 'connected';
    case 'pending':
      return 'pending';
    case 'failed':
    case 'degraded':
      return 'failed';
    case 'disabled':
      return 'disabled';
    case 'not_configured':
      return 'not_configured';
    default:
      return 'unknown';
  }
}

export type NetworkHintKey = 'vk' | 'tg' | 'max' | 'other';

export function networkHintKey(network: string | undefined | null): NetworkHintKey {
  if (network === 'vk' || network === 'tg' || network === 'max') {
    return network;
  }
  return 'other';
}

export function isRepairableStatus(status: string | undefined | null): boolean {
  const ui = toEventSubscriptionUiStatus(status);
  return ui === 'failed' || ui === 'pending' || ui === 'disabled';
}

export function isConnectableStatus(status: string | undefined | null): boolean {
  return toEventSubscriptionUiStatus(status) === 'not_configured';
}

export function isNotConfiguredSubscription(
  sub: Pick<EventSubscriptionResponse, 'status'> & { configured?: boolean },
): boolean {
  return sub.configured === false || toEventSubscriptionUiStatus(sub.status) === 'not_configured';
}

export type EventSubscriptionView = EventSubscriptionResponse & {
  uiStatus: EventSubscriptionUiStatus;
};
