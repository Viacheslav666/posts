'use client';

import { Input } from '@posts/ui';
import { useTranslations } from 'next-intl';
import { useMemo, useState } from 'react';

import { useOrdKktu } from '../hooks/use-ord-queries';

type KktuPickerProps = {
  value?: string;
  invalid?: boolean;
  onChange: (code: string) => void;
};

export function KktuPicker({ value, invalid, onChange }: KktuPickerProps) {
  const t = useTranslations('editor.ad');
  const [query, setQuery] = useState('');
  const dictQuery = useOrdKktu(true, query);

  const items = useMemo(() => dictQuery.data ?? [], [dictQuery.data]);

  return (
    <div className="flex flex-col gap-1 text-sm sm:col-span-2">
      <span>{t('kktu')}</span>
      <Input
        value={query}
        aria-label={t('kktuSearch')}
        placeholder={t('kktuSearch')}
        data-testid="ad-kktu-search"
        onChange={(event) => setQuery(event.target.value)}
      />
      <ul
        className="max-h-40 overflow-auto rounded-md border border-border"
        data-testid="ad-kktu-results"
      >
        {items.length === 0 ? (
          <li className="px-3 py-2 text-xs text-muted-foreground">{t('kktuEmpty')}</li>
        ) : (
          items.slice(0, 40).map((item) => {
            const code = item.code ?? '';
            const selected = value === code;
            return (
              <li key={code}>
                <button
                  type="button"
                  className={`flex w-full items-start gap-2 px-3 py-1.5 text-left text-sm hover:bg-muted ${
                    selected ? 'bg-muted font-medium' : ''
                  }`}
                  data-testid={`ad-kktu-option-${code}`}
                  onClick={() => onChange(code)}
                >
                  <span className="font-mono text-xs">{code}</span>
                  <span>{item.name}</span>
                </button>
              </li>
            );
          })
        )}
      </ul>
      <select
        className="h-10 rounded-md border border-input bg-background px-3 text-sm"
        value={value ?? ''}
        aria-label={t('kktu')}
        aria-invalid={invalid}
        data-testid="ad-kktu"
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="">{t('kktuPlaceholder')}</option>
        {items.map((item) => (
          <option key={item.code} value={item.code}>
            {item.code} {item.name}
          </option>
        ))}
        {value && !items.some((item) => item.code === value) ? (
          <option value={value}>{value}</option>
        ) : null}
      </select>
    </div>
  );
}
