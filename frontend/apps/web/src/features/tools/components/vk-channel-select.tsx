'use client';

import type { Channel } from '@posts/api-client';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@posts/ui';

type VkChannelSelectProps = {
  channels: Channel[];
  value: string;
  onChange: (channelId: string) => void;
};

export function VkChannelSelect({ channels, value, onChange }: VkChannelSelectProps) {
  return (
    <label className="block space-y-1 text-sm">
      <span className="font-medium">Сообщество VK</span>
      <Select value={value} onValueChange={onChange}>
        <SelectTrigger data-testid="tools-channel-select" aria-label="Сообщество VK">
          <SelectValue placeholder="Выберите сообщество" />
        </SelectTrigger>
        <SelectContent>
          {channels.map((channel) => (
            <SelectItem key={channel.id} value={channel.id ?? ''}>
              {channel.title ?? channel.id}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </label>
  );
}
