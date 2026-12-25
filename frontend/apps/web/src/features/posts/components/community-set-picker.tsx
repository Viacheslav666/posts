'use client';

import type { Channel, ChannelSet } from '@posts/api-client';
import { Input } from '@posts/ui';
import { useMemo, useState } from 'react';

import { channelTypeLabel } from '@/features/channels/model/channel-type-label';

import { uniqueIds } from '../model/batch-schedule';

type CommunitySetPickerProps = {
  channels: Channel[];
  sets: ChannelSet[];
  selectedIds: string[];
  onChange: (ids: string[]) => void;
  searchPlaceholder: string;
  setsLabel: string;
  communitiesLabel: string;
  selectedLabel: string;
  emptyLabel: string;
  vkOnly?: boolean;
};

export function CommunitySetPicker({
  channels,
  sets,
  selectedIds,
  onChange,
  searchPlaceholder,
  setsLabel,
  communitiesLabel,
  selectedLabel,
  emptyLabel,
  vkOnly = false,
}: CommunitySetPickerProps) {
  const [query, setQuery] = useState('');
  const available = useMemo(
    () =>
      channels.filter((channel) => {
        if (!channel.id || channel.status === 'disabled') {
          return false;
        }
        if (vkOnly && channel.network !== 'vk') {
          return false;
        }
        return true;
      }),
    [channels, vkOnly],
  );

  const filtered = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('ru-RU');
    if (!q) {
      return available;
    }
    return available.filter((channel) => {
      const title = (channel.title ?? '').toLocaleLowerCase('ru-RU');
      const username = (channel.username ?? '').toLocaleLowerCase('ru-RU');
      const type = channelTypeLabel(channel.type).toLocaleLowerCase('ru-RU');
      return title.includes(q) || username.includes(q) || type.includes(q);
    });
  }, [available, query]);

  const toggle = (id: string) => {
    onChange(selectedIds.includes(id) ? selectedIds.filter((item) => item !== id) : [...selectedIds, id]);
  };

  const applySet = (set: ChannelSet) => {
    const allowed = new Set(available.map((channel) => channel.id!));
    const fromSet = (set.channelIds ?? []).filter((id) => allowed.has(id));
    onChange(uniqueIds([...selectedIds, ...fromSet]));
  };

  return (
    <section className="space-y-3" data-testid="community-set-picker">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-sm font-semibold">{communitiesLabel}</h2>
        <p className="text-xs text-muted-foreground">{selectedLabel}</p>
      </div>
      {sets.length > 0 ? (
        <div className="space-y-2">
          <p className="text-xs font-medium text-muted-foreground">{setsLabel}</p>
          <div className="flex flex-wrap gap-2">
            {sets.map((set) => (
              <button
                key={set.id}
                type="button"
                className="rounded-full border border-border px-3 py-1 text-xs hover:bg-muted"
                data-testid={`pick-set-${set.id}`}
                onClick={() => applySet(set)}
              >
                {set.name} ({(set.channelIds ?? []).length})
              </button>
            ))}
          </div>
        </div>
      ) : null}
      <Input
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        placeholder={searchPlaceholder}
        data-testid="community-set-search"
      />
      {filtered.length === 0 ? (
        <p className="text-sm text-muted-foreground">{emptyLabel}</p>
      ) : (
        <ul className="max-h-64 space-y-1 overflow-y-auto rounded-md border border-border p-2">
          {filtered.map((channel) => (
            <li key={channel.id}>
              <label className="flex cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 hover:bg-muted/60">
                <input
                  type="checkbox"
                  checked={selectedIds.includes(channel.id!)}
                  onChange={() => toggle(channel.id!)}
                />
                <span className="min-w-0 flex-1 truncate text-sm">
                  {channel.title ?? channel.username ?? channel.id}
                </span>
                <span className="shrink-0 text-xs text-muted-foreground">
                  {channelTypeLabel(channel.type)}
                </span>
              </label>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
