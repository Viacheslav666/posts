'use client';

import type { Channel } from '@posts/api-client';
import { Input } from '@posts/ui';
import { useMemo, useState } from 'react';

type VkChannelSelectProps = {
  channels: Channel[];
  value: string;
  onChange: (channelId: string) => void;
  label?: string;
};

export function matchVkChannels(channels: Channel[], query: string) {
  const needle = query.trim().toLocaleLowerCase('ru').replace(/^@/, '');
  if (!needle) {
    return channels;
  }
  return channels.filter((channel) =>
    [channel.title, channel.username, channel.externalId, channel.id].some((value) =>
      value?.toLocaleLowerCase('ru').includes(needle),
    ),
  );
}

export function VkChannelSelect({
  channels,
  value,
  onChange,
  label = 'Сообщество или профиль VK',
}: VkChannelSelectProps) {
  const [query, setQuery] = useState('');
  const matches = useMemo(() => matchVkChannels(channels, query), [channels, query]);
  const selected = channels.find((channel) => channel.id === value);

  return (
    <div className="space-y-2 text-sm" data-testid="tools-channel-select">
      <span className="font-medium">{label}</span>
      <Input
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        placeholder="Поиск по названию, адресу или ID"
        aria-label="Поиск сообщества или профиля"
        data-testid="tools-channel-search"
      />
      <p className="text-muted-foreground">
        Выбрано: {selected ? `${selected.title ?? selected.id}${selected.externalId ? ` (${selected.externalId})` : ''}` : 'не выбрано'}
      </p>
      <div className="max-h-56 space-y-1 overflow-auto rounded-md border border-border p-2">
        {matches.length === 0 ? (
          <p className="px-1 py-2 text-muted-foreground">Ничего не найдено. Измените запрос.</p>
        ) : (
          matches.map((channel) => {
            const active = channel.id === value;
            return (
              <button
                key={channel.id}
                type="button"
                className={`flex w-full flex-col rounded-md px-2 py-1.5 text-left hover:bg-muted ${
                  active ? 'bg-muted font-medium' : ''
                }`}
                onClick={() => onChange(channel.id ?? '')}
                data-testid={`tools-channel-option-${channel.id}`}
              >
                <span>{channel.title ?? channel.id}</span>
                <span className="text-xs text-muted-foreground">
                  {[channel.username, channel.externalId].filter(Boolean).join(' · ') || channel.id}
                </span>
              </button>
            );
          })
        )}
      </div>
    </div>
  );
}
