'use client';

import type { Channel } from '@posts/api-client';
import { NetworkIcon, cn } from '@posts/ui';
import { useTranslations } from 'next-intl';
import { useMemo, useState } from 'react';

import { toSocialNetwork } from '@/features/channels/model/network-map';

import type { TargetNetwork } from '../model/types';
import { TARGET_NETWORKS } from '../model/types';

const PAGE_SIZE = 40;

export type TargetMultiPickerProps = {
  channels: Channel[];
  value: string[];
  onChange: (ids: string[]) => void;
  /** Source channel id: excluded from selection. */
  excludeChannelId?: string | null;
  networks?: TargetNetwork[];
  disabled?: boolean;
  className?: string;
  error?: string;
};

export function matchTargetChannels(channels: Channel[], query: string): Channel[] {
  const needle = query.trim().toLocaleLowerCase('ru').replace(/^@/, '');
  if (!needle) {
    return channels;
  }
  return channels.filter((channel) =>
    [channel.title, channel.username, channel.externalId, channel.network, channel.id].some((value) =>
      value?.toLocaleLowerCase('ru').includes(needle),
    ),
  );
}

export function TargetMultiPicker({
  channels,
  value,
  onChange,
  excludeChannelId,
  networks = TARGET_NETWORKS,
  disabled,
  className,
  error,
}: TargetMultiPickerProps) {
  const t = useTranslations('automations.crosspost.targets');
  const [filter, setFilter] = useState('');
  const [networkFilter, setNetworkFilter] = useState<TargetNetwork | 'all'>('all');
  const [onlySelected, setOnlySelected] = useState(false);
  const [limit, setLimit] = useState(PAGE_SIZE);

  const eligible = useMemo(() => {
    return channels.filter((channel) => {
      if (!channel.id || channel.id === excludeChannelId) return false;
      if (channel.network && !networks.includes(channel.network as TargetNetwork)) return false;
      return true;
    });
  }, [channels, excludeChannelId, networks]);

  const selectedSet = useMemo(() => new Set(value), [value]);

  const filtered = useMemo(() => {
    const scoped = eligible.filter((channel) => {
      if (networkFilter !== 'all' && channel.network !== networkFilter) return false;
      if (onlySelected && !selectedSet.has(channel.id!)) return false;
      return true;
    });
    return matchTargetChannels(scoped, filter);
  }, [eligible, filter, networkFilter, onlySelected, selectedSet]);

  const visible = filtered.slice(0, limit);
  const selectableVisible = filtered.filter((channel) => channel.status === 'active' && channel.id);

  const toggle = (channelId: string) => {
    if (value.includes(channelId)) {
      onChange(value.filter((id) => id !== channelId));
    } else {
      onChange([...value, channelId]);
    }
  };

  const selectedChannels = value
    .map((id) => channels.find((channel) => channel.id === id))
    .filter((channel): channel is Channel => Boolean(channel));

  return (
    <section
      className={cn('space-y-3 rounded-lg border border-border p-4', className)}
      data-testid="crosspost-target-picker"
    >
      <div className="space-y-1">
        <h2 className="text-base font-semibold">{t('label')}</h2>
        <p className="text-sm text-muted-foreground">{t('hint')}</p>
      </div>

      <div className="flex flex-wrap items-center gap-2 text-sm">
        <span data-testid="crosspost-target-selected-count">{t('selectedCount', { count: value.length })}</span>
        {value.length > 0 ? (
          <button
            type="button"
            className="text-primary"
            disabled={disabled}
            onClick={() => onChange([])}
          >
            {t('clear')}
          </button>
        ) : null}
      </div>

      {selectedChannels.length > 0 ? (
        <ul className="flex flex-wrap gap-1.5" aria-label={t('selectedList')}>
          {selectedChannels.map((channel) => (
            <li key={channel.id}>
              <button
                type="button"
                disabled={disabled}
                className="inline-flex max-w-full items-center gap-1 rounded-full border border-border bg-muted/50 px-2 py-0.5 text-xs"
                onClick={() => channel.id && toggle(channel.id)}
              >
                <span className="truncate">{channel.title ?? channel.username ?? channel.id}</span>
                <span aria-hidden>×</span>
              </button>
            </li>
          ))}
        </ul>
      ) : null}

      <label htmlFor="crosspost-target-search" className="sr-only">
        {t('search')}
      </label>
      <input
        id="crosspost-target-search"
        type="search"
        value={filter}
        disabled={disabled}
        placeholder={t('search')}
        data-testid="crosspost-target-search"
        className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        onChange={(event) => {
          setFilter(event.target.value);
          setLimit(PAGE_SIZE);
        }}
      />

      <div className="flex flex-wrap gap-1.5" role="group" aria-label={t('networkFilter')}>
        <button
          type="button"
          className={cn(
            'rounded-md border px-2 py-1 text-xs',
            networkFilter === 'all' ? 'border-primary bg-primary/10 text-primary' : 'border-border',
          )}
          onClick={() => {
            setNetworkFilter('all');
            setLimit(PAGE_SIZE);
          }}
        >
          {t('allNetworks')}
        </button>
        {networks.map((network) => (
          <button
            key={network}
            type="button"
            className={cn(
              'rounded-md border px-2 py-1 text-xs uppercase',
              networkFilter === network ? 'border-primary bg-primary/10 text-primary' : 'border-border',
            )}
            onClick={() => {
              setNetworkFilter(network);
              setLimit(PAGE_SIZE);
            }}
          >
            {network}
          </button>
        ))}
      </div>

      <div className="flex flex-wrap gap-3 text-sm">
        <label className="inline-flex items-center gap-2">
          <input
            type="checkbox"
            checked={onlySelected}
            disabled={disabled}
            onChange={(event) => {
              setOnlySelected(event.target.checked);
              setLimit(PAGE_SIZE);
            }}
          />
          {t('onlySelected')}
        </label>
        <button
          type="button"
          className="text-primary disabled:opacity-50"
          disabled={disabled || selectableVisible.length === 0}
          data-testid="crosspost-target-select-found"
          onClick={() =>
            onChange([...new Set([...value, ...selectableVisible.map((channel) => channel.id!)])])
          }
        >
          {t('selectFound', { count: selectableVisible.length })}
        </button>
      </div>

      <ul
        role="listbox"
        aria-multiselectable
        aria-label={t('listLabel')}
        className="max-h-72 divide-y divide-border overflow-y-auto rounded-md border border-border"
      >
        {filtered.length === 0 ? (
          <li className="px-3 py-4 text-sm text-muted-foreground">{t('empty')}</li>
        ) : null}
        {visible.map((channel) => {
          const selected = selectedSet.has(channel.id!);
          const iconNetwork = toSocialNetwork(channel.network ?? '');
          const unavailable = channel.status !== 'active';
          return (
            <li key={channel.id}>
              <button
                type="button"
                role="option"
                aria-selected={selected}
                disabled={disabled || unavailable}
                data-testid={`crosspost-target-${channel.id}`}
                className={cn(
                  'flex w-full items-center gap-3 px-3 py-2.5 text-left text-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                  selected ? 'bg-primary/10' : 'hover:bg-muted/60',
                  unavailable && 'opacity-50',
                )}
                onClick={() => channel.id && toggle(channel.id)}
              >
                <input
                  type="checkbox"
                  checked={selected}
                  readOnly
                  tabIndex={-1}
                  className="h-4 w-4"
                  aria-hidden
                />
                {iconNetwork ? <NetworkIcon network={iconNetwork} size="sm" /> : null}
                <span className="min-w-0 flex-1 truncate font-medium">
                  {channel.title ?? channel.username ?? channel.id}
                </span>
                <span className="shrink-0 text-xs uppercase text-muted-foreground">{channel.network}</span>
              </button>
            </li>
          );
        })}
      </ul>
      {filtered.length > limit ? (
        <button
          type="button"
          className="text-sm text-primary"
          data-testid="crosspost-target-show-more"
          onClick={() => setLimit((current) => current + PAGE_SIZE)}
        >
          {t('showMore', { shown: visible.length, total: filtered.length })}
        </button>
      ) : null}
      {error ? (
        <p role="alert" className="text-xs text-destructive">
          {error}
        </p>
      ) : null}
    </section>
  );
}
