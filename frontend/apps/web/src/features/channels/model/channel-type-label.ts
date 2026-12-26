import type { Channel } from '@posts/api-client';

export type ChannelEntityType = NonNullable<Channel['type']>;

const LABELS: Record<ChannelEntityType, string> = {
  profile: 'Личная страница',
  page: 'Публичная страница',
  group: 'Группа',
  channel: 'Канал',
  chat: 'Чат',
};

export function channelTypeLabel(type: Channel['type'] | undefined): string {
  if (!type) {
    return 'Подключение';
  }
  return LABELS[type] ?? 'Подключение';
}

export function isPersonalPage(type: Channel['type'] | undefined): boolean {
  return type === 'profile';
}
