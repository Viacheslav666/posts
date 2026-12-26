'use client';

import type { Channel } from '@posts/api-client';
import { Button, Input } from '@posts/ui';
import { useMemo, useState } from 'react';

import { matchVkChannels } from './vk-channel-select';

type VkChannelMultiSelectProps = {
  channels: Channel[];
  value: string[];
  onChange: (channelIds: string[]) => void;
};

export function VkChannelMultiSelect({ channels, value, onChange }: VkChannelMultiSelectProps) {
  const [query, setQuery] = useState('');
  const matches = useMemo(() => matchVkChannels(channels, query), [channels, query]);
  const selected = new Set(value);

  const toggle = (channelId: string) => {
    if (selected.has(channelId)) {
      onChange(value.filter((id) => id !== channelId));
      return;
    }
    onChange([...value, channelId]);
  };

  return (
    <div className="space-y-2 text-sm" data-testid="wall-audit-channel-select">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="font-medium">Сообщества для обхода</span>
        <div className="flex gap-2">
          <Button
            type="button"
            variant="outline"
            data-testid="wall-audit-select-visible"
            onClick={() => onChange(Array.from(new Set([...value, ...matches.map((channel) => channel.id ?? '')].filter(Boolean))))}
          >
            Выбрать найденные
          </Button>
          <Button type="button" variant="outline" data-testid="wall-audit-clear-selected" onClick={() => onChange([])}>
            Снять выбор
          </Button>
        </div>
      </div>
      <Input
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        placeholder="Поиск по названию, адресу или ID"
        aria-label="Поиск сообществ"
        data-testid="wall-audit-channel-search"
      />
      <p className="text-muted-foreground">Выбрано сообществ: {value.length}</p>
      <div className="max-h-64 space-y-1 overflow-auto rounded-md border border-border p-2">
        {matches.length === 0 ? (
          <p className="px-1 py-2 text-muted-foreground">Ничего не найдено. Измените запрос.</p>
        ) : (
          matches.map((channel) => {
            const id = channel.id ?? '';
            const active = selected.has(id);
            return (
              <label
                key={id}
                className={`flex cursor-pointer items-start gap-2 rounded-md px-2 py-1.5 hover:bg-muted ${
                  active ? 'bg-muted' : ''
                }`}
              >
                <input
                  type="checkbox"
                  className="mt-1"
                  checked={active}
                  onChange={() => toggle(id)}
                  data-testid={`wall-audit-channel-${id}`}
                />
                <span>
                  <span className="block">{channel.title ?? id}</span>
                  <span className="text-xs text-muted-foreground">
                    {[channel.username, channel.externalId].filter(Boolean).join(' · ') || id}
                  </span>
                </span>
              </label>
            );
          })
        )}
      </div>
    </div>
  );
}
