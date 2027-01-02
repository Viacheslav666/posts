import type { VkAccountConnection } from '@posts/api-client';

export function vkPublicationNotice(account?: VkAccountConnection) {
  if (!account) return 'vkUnknown';
  if (account.reauthRecommended || account.connectionState === 'REAUTH_REQUIRED')
    return 'vkReconnect';
  if (account.publishingPaused) return 'vkPaused';
  if (!account.scopesConfirmed) return 'vkUnconfirmed';
  if (account.connectionState === 'PARTIAL_PERMISSIONS') return 'vkPartial';
  return null;
}
