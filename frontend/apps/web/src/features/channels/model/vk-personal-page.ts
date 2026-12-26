export type VkPersonalPageLike = {
  network?: string | null;
  type?: string | null;
  externalId?: string | null;
  status?: string | null;
};

/**
 * VK personal wall: explicit type `profile`, or a non-community owner id
 * when the type is not a group or public page.
 */
export function isVkPersonalPage(channel: VkPersonalPageLike): boolean {
  if (channel.network !== 'vk') {
    return false;
  }
  const type = channel.type?.trim().toLowerCase() ?? '';
  if (type === 'profile') {
    return true;
  }
  if (type === 'group' || type === 'page') {
    return false;
  }
  const externalId = channel.externalId?.trim() ?? '';
  return externalId.length > 0 && !externalId.startsWith('-');
}

/** VK ID OAuth cannot publish to a personal wall. Reconnect with the same VK ID does not help. */
export function isVkPersonalPagePublishBlocked(channel: VkPersonalPageLike): boolean {
  return isVkPersonalPage(channel) && channel.status === 'no_permissions';
}

/**
 * Attention list is "connections that need attention". A personal page whose only
 * issue is the VK ID wall restriction is not a broken connection. A real token
 * problem still belongs in the list, with its personal-page label.
 */
export function needsCommunityAttention(channel: VkPersonalPageLike): boolean {
  if (isVkPersonalPagePublishBlocked(channel)) {
    return false;
  }
  return channel.status === 'reauth_required' || channel.status === 'no_permissions';
}
