'use client';

import type { Channel } from '@posts/api-client';
import { useState } from 'react';

export function matchGroups(groups: Channel[], query: string) {
  const needle = query.trim().toLocaleLowerCase('ru').replace(/^@/, '');
  return groups.filter((g) =>
    [g.title, g.username, g.externalId].some((v) => v?.toLocaleLowerCase('ru').includes(needle)),
  );
}

type Props = {
  groups: Channel[];
  selected: string[];
  onChange: (ids: string[]) => void;
  multiple?: boolean;
};

export function GroupPicker({ groups, selected, onChange, multiple = false }: Props) {
  const [query, setQuery] = useState('');
  const [onlySelected, setOnlySelected] = useState(false);
  const [limit, setLimit] = useState(40);
  const ids = new Set(selected);
  const matches = matchGroups(onlySelected ? groups.filter((g) => ids.has(g.id!)) : groups, query);
  const available = matches.filter((g) => g.id && g.status === 'active');
  const current = groups.find((g) => g.id === selected[0]);
  const label = multiple ? 'Группы для публикации' : 'Группа';

  return (
    <details className="relative min-w-44">
      <summary className="max-w-full cursor-pointer break-words rounded-md border bg-background px-3 py-2 text-sm">
        {label}:{' '}
        {multiple
          ? 'Выбрано ' + selected.length
          : (current?.title ?? (selected.length ? 'Недоступна' : 'Все группы'))}
      </summary>
      <div className="absolute left-0 z-30 mt-1 grid max-h-[60vh] w-[min(22rem,80vw)] gap-2 overflow-auto rounded-lg border bg-background p-3 text-sm shadow-lg">
        <input
          aria-label="Поиск групп"
          placeholder="Название, адрес или ID"
          className="rounded border bg-background p-2"
          value={query}
          onChange={(e) => {
            setQuery(e.target.value);
            setLimit(40);
          }}
        />
        <button
          type="button"
          className="text-left text-primary"
          onClick={() => {
            onChange([]);
            setOnlySelected(false);
          }}
        >
          {multiple ? 'Снять выбор' : 'Все группы'}
        </button>
        {multiple && (
          <>
            <label>
              <input
                type="checkbox"
                checked={onlySelected}
                onChange={(e) => setOnlySelected(e.target.checked)}
              />{' '}
              Только выбранные
            </label>
            <button
              type="button"
              disabled={!available.length}
              className="text-left text-primary"
              onClick={() => onChange([...new Set([...selected, ...available.map((g) => g.id!)])])}
            >
              Выбрать все найденные ({available.length})
            </button>
          </>
        )}
        {!matches.length && (
          <button
            type="button"
            onClick={() => {
              setQuery('');
              setOnlySelected(false);
            }}
          >
            Группы не найдены. Сбросить поиск
          </button>
        )}
        {matches.slice(0, limit).map((g) => (
          <label key={g.id} className="flex items-center gap-2 rounded p-1 hover:bg-muted">
            <input
              type={multiple ? 'checkbox' : 'radio'}
              checked={ids.has(g.id!)}
              disabled={multiple && g.status !== 'active' && !ids.has(g.id!)}
              onChange={(e) => {
                if (multiple)
                  onChange(e.target.checked ? [...selected, g.id!] : selected.filter((id) => id !== g.id));
                else {
                  onChange([g.id!]);
                  e.currentTarget.closest('details')?.removeAttribute('open');
                }
              }}
            />
            <span className="break-all">
              {g.title} · {g.username ?? g.externalId}
              {g.status !== 'active' && (g.status === 'disabled' ? ' (отключена)' : ' (проверьте доступ)')}
            </span>
          </label>
        ))}
        {matches.length > limit && (
          <button type="button" onClick={() => setLimit(limit + 40)}>
            Показать ещё
          </button>
        )}
      </div>
    </details>
  );
}
