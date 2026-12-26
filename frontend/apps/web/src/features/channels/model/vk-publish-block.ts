import { isVkPersonalPagePublishBlocked } from './vk-personal-page';

export const VK_PUBLISH_BLOCKED_MESSAGE =
  'Публикация на личную страницу ВКонтакте недоступна при подключении через VK ID. Личную страницу можно отключить. Сообщества это не затрагивает.';

type VkChannelLike = {
  id: string;
  network: string;
  type?: string;
  externalId?: string;
  status?: string;
  statusReason?: string;
};

/** Reason to show before scheduling, when a selected VK channel cannot post. */
export function vkPublishBlockReason(
  channels: VkChannelLike[],
  selectedIds: string[],
): string | null {
  const blocked = channels.find(
    (channel) =>
      selectedIds.includes(channel.id) &&
      channel.network === 'vk' &&
      channel.status === 'no_permissions',
  );
  if (!blocked) return null;
  if (isVkPersonalPagePublishBlocked(blocked)) {
    return VK_PUBLISH_BLOCKED_MESSAGE;
  }
  const reason = blocked.statusReason?.trim();
  return reason ? reason : VK_PUBLISH_BLOCKED_MESSAGE;
}
