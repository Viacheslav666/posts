'use client';

import type { Channel } from '@posts/api-client';
import { Button, Input, cn } from '@posts/ui';
import { useMemo, useState } from 'react';

export type CommunityPickerItem = Pick<Channel, 'id' | 'title' | 'username' | 'externalId' | 'status'>;

export function matchCommunities<T extends CommunityPickerItem>(communities: T[], query: string): T[] {
  const needle = query.trim().toLocaleLowerCase('ru').replace(/^@/, '');
  if (!needle) {
    return communities;
  }
  return communities.filter((community) =>
    [community.title, community.username, community.externalId, community.id].some((value) =>
      value?.toLocaleLowerCase('ru').replace(/^@/, '').includes(needle),
    ),
  );
}

export function communityLabel(community: CommunityPickerItem): string {
  return community.title?.trim() || community.username?.trim() || community.externalId || community.id || 'Сообщество';
}

export function communityDisplayId(community: CommunityPickerItem): string {
  const external = community.externalId?.trim();
  if (external) {
    return external.replace(/^-/, '');
  }
  const username = community.username?.trim();
  if (username) {
    return username.replace(/^@/, '');
  }
  return community.id ?? '';
}

export function parseVkGroupId(externalId?: string | null): number | undefined {
  if (!externalId) {
    return undefined;
  }
  const digits = externalId.trim().replace(/^-/, '');
  if (!/^\d+$/.test(digits)) {
    return undefined;
  }
  const parsed = Number.parseInt(digits, 10);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : undefined;
}

type CommunityPickerSharedProps = {
  communities: CommunityPickerItem[];
  disabled?: boolean;
  className?: string;
  listClassName?: string;
  searchPlaceholder?: string;
  emptyText?: string;
  testId?: string;
  id?: string;
};

type CommunityPickerMultipleProps = CommunityPickerSharedProps & {
  mode: 'multiple';
  value: string[];
  onChange: (ids: string[]) => void;
};

type CommunityPickerSingleProps = CommunityPickerSharedProps & {
  mode?: 'single';
  value: string;
  onChange: (id: string) => void;
  allowEmpty?: boolean;
  emptyLabel?: string;
};

export type CommunityPickerProps = CommunityPickerMultipleProps | CommunityPickerSingleProps;

export function CommunityPicker(props: CommunityPickerProps) {
  const {
    communities,
    disabled,
    className,
    listClassName,
    searchPlaceholder = 'Поиск по названию или ID',
    emptyText = 'Сообщества не найдены',
    testId = 'community-picker',
    id = 'community-picker',
  } = props;
  const [query, setQuery] = useState('');
  const filtered = useMemo(() => matchCommunities(communities, query), [communities, query]);
  const selectableIds = filtered.map((community) => community.id).filter((value): value is string => Boolean(value));
  const selectedIds = useMemo(
    () => (props.mode === 'multiple' ? props.value : props.value ? [props.value] : []),
    [props.mode, props.value],
  );
  const selectedSet = useMemo(() => new Set(selectedIds), [selectedIds]);
  const total = communities.filter((community) => community.id).length;

  return (
    <div className={cn('space-y-2', className)} data-testid={testId}>
      <label htmlFor={`${id}-search`} className="sr-only">
        {searchPlaceholder}
      </label>
      <Input
        id={`${id}-search`}
        type="search"
        value={query}
        disabled={disabled}
        placeholder={searchPlaceholder}
        data-testid={`${testId}-search`}
        onChange={(event) => setQuery(event.target.value)}
      />

      {props.mode === 'multiple' ? (
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <span data-testid={`${testId}-count`}>
            Выбрано: {selectedIds.length} из {total}
          </span>
          <Button
            type="button"
            size="sm"
            variant="outline"
            disabled={disabled || selectableIds.length === 0}
            data-testid={`${testId}-select-found`}
            onClick={() => props.onChange([...new Set([...props.value, ...selectableIds])])}
          >
            Выбрать найденные
          </Button>
          <Button
            type="button"
            size="sm"
            variant="outline"
            disabled={disabled || selectedIds.length === 0}
            data-testid={`${testId}-clear`}
            onClick={() => props.onChange([])}
          >
            Снять выбор
          </Button>
        </div>
      ) : null}

      <ul
        role="listbox"
        aria-label="Список сообществ"
        aria-multiselectable={props.mode === 'multiple'}
        className={cn('max-h-56 divide-y divide-border overflow-y-auto rounded-md border border-border', listClassName)}
        data-testid={`${testId}-list`}
      >
        {props.mode !== 'multiple' && props.allowEmpty ? (
          <li>
            <label className="flex cursor-pointer items-center gap-2 px-3 py-2 text-sm hover:bg-muted/60">
              <input
                type="radio"
                name={`${id}-choice`}
                checked={!props.value}
                disabled={disabled}
                onChange={() => props.onChange('')}
              />
              <span>{props.emptyLabel ?? 'Все сообщества'}</span>
            </label>
          </li>
        ) : null}
        {filtered.length === 0 ? (
          <li className="px-3 py-3 text-sm text-muted-foreground">{emptyText}</li>
        ) : (
          filtered.map((community) => {
            const communityId = community.id ?? '';
            const selected = selectedSet.has(communityId);
            const displayId = communityDisplayId(community);
            return (
              <li key={communityId || communityLabel(community)}>
                <label
                  className={cn(
                    'flex cursor-pointer items-start gap-2 px-3 py-2 text-sm hover:bg-muted/60',
                    selected && 'bg-primary/10',
                    disabled && 'cursor-not-allowed opacity-60',
                  )}
                  data-testid={`${testId}-item-${communityId}`}
                >
                  <input
                    type={props.mode === 'multiple' ? 'checkbox' : 'radio'}
                    name={props.mode === 'multiple' ? undefined : `${id}-choice`}
                    className="mt-1"
                    checked={selected}
                    disabled={disabled || !communityId}
                    onChange={(event) => {
                      if (!communityId) {
                        return;
                      }
                      if (props.mode === 'multiple') {
                        props.onChange(
                          event.target.checked
                            ? [...props.value, communityId]
                            : props.value.filter((item) => item !== communityId),
                        );
                        return;
                      }
                      props.onChange(communityId);
                    }}
                  />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium">{communityLabel(community)}</span>
                    {displayId ? (
                      <span className="block truncate text-xs text-muted-foreground">ID {displayId}</span>
                    ) : null}
                  </span>
                </label>
              </li>
            );
          })
        )}
      </ul>
    </div>
  );
}
