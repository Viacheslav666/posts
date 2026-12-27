'use client';

import { Input } from '@posts/ui';
import { useTranslations } from 'next-intl';
import { useEffect, useId, useMemo, useRef, useState } from 'react';

import { useOrdKktu } from '../hooks/use-ord-queries';

type KktuItem = {
  code?: string;
  name?: string;
};

type KktuPickerProps = {
  value?: string;
  invalid?: boolean;
  onChange: (code: string) => void;
};

function formatKktu(item: KktuItem | undefined, fallback = ''): string {
  if (!item?.code) {
    return fallback;
  }
  return item.name ? `${item.code} ${item.name}` : item.code;
}

export function KktuPicker({ value, invalid, onChange }: KktuPickerProps) {
  const t = useTranslations('editor.ad');
  const listId = useId();
  const rootRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState(false);
  const [query, setQuery] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);
  const [selectedItem, setSelectedItem] = useState<KktuItem | undefined>();

  const dictQuery = useOrdKktu(true, open ? (typed ? query : '') : (value ?? ''));
  const items = useMemo(() => dictQuery.data ?? [], [dictQuery.data]);
  const visible = items.slice(0, 40);

  useEffect(() => {
    if (!value) {
      setSelectedItem(undefined);
      return;
    }
    const match = items.find((item) => item.code === value);
    if (match) {
      setSelectedItem(match);
    }
  }, [items, value]);

  useEffect(() => {
    if (!open) {
      return;
    }
    const onPointerDown = (event: MouseEvent) => {
      if (!rootRef.current?.contains(event.target as Node)) {
        setOpen(false);
        setTyped(false);
        setQuery('');
      }
    };
    document.addEventListener('mousedown', onPointerDown);
    return () => document.removeEventListener('mousedown', onPointerDown);
  }, [open]);

  const selectedLabel = formatKktu(
    selectedItem?.code === value ? selectedItem : items.find((item) => item.code === value),
    value ?? '',
  );
  const inputValue = open && typed ? query : selectedLabel;

  const close = () => {
    setOpen(false);
    setTyped(false);
    setQuery('');
  };

  const choose = (item: KktuItem) => {
    const code = item.code ?? '';
    if (!code) {
      return;
    }
    setSelectedItem(item);
    onChange(code);
    close();
  };

  return (
    <div ref={rootRef} className="relative flex flex-col gap-1 text-sm sm:col-span-2">
      <span>{t('kktu')}</span>
      <Input
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-label={t('kktu')}
        aria-invalid={invalid}
        autoComplete="off"
        value={inputValue}
        placeholder={open ? t('kktuSearch') : t('kktuPlaceholder')}
        data-testid="ad-kktu"
        onFocus={() => {
          setOpen(true);
          setTyped(false);
          setQuery('');
          setActiveIndex(0);
        }}
        onChange={(event) => {
          const next = event.target.value;
          setOpen(true);
          setTyped(true);
          setQuery(next);
          setActiveIndex(0);
          if (!next && value) {
            setSelectedItem(undefined);
            onChange('');
          }
        }}
        onKeyDown={(event) => {
          if (event.key === 'ArrowDown') {
            event.preventDefault();
            setOpen(true);
            setActiveIndex((index) => Math.min(index + 1, Math.max(visible.length - 1, 0)));
            return;
          }
          if (event.key === 'ArrowUp') {
            event.preventDefault();
            setActiveIndex((index) => Math.max(index - 1, 0));
            return;
          }
          if (event.key === 'Enter' && open) {
            event.preventDefault();
            const item = visible[activeIndex];
            if (item) {
              choose(item);
            }
            return;
          }
          if (event.key === 'Escape') {
            event.preventDefault();
            close();
          }
        }}
      />
      {open ? (
        <ul
          id={listId}
          role="listbox"
          aria-label={t('kktu')}
          className="absolute left-0 right-0 top-full z-20 mt-1 max-h-40 overflow-auto rounded-md border border-border bg-popover shadow-md"
          data-testid="ad-kktu-results"
        >
          {visible.length === 0 ? (
            <li className="px-3 py-2 text-xs text-muted-foreground">{t('kktuEmpty')}</li>
          ) : (
            visible.map((item, index) => {
              const code = item.code ?? '';
              const selected = value === code;
              return (
                <li key={code} role="presentation">
                  <button
                    type="button"
                    role="option"
                    aria-selected={selected}
                    className={`flex w-full items-start gap-2 px-3 py-1.5 text-left text-sm hover:bg-muted ${
                      selected || index === activeIndex ? 'bg-muted font-medium' : ''
                    }`}
                    data-testid={`ad-kktu-option-${code}`}
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => choose(item)}
                  >
                    <span className="font-mono text-xs">{code}</span>
                    <span>{item.name}</span>
                  </button>
                </li>
              );
            })
          )}
        </ul>
      ) : null}
    </div>
  );
}
