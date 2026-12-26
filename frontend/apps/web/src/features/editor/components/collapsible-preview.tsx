'use client';

import { useState, type ReactNode } from 'react';
import { useTranslations } from 'next-intl';

type CollapsiblePreviewProps = {
  children: ReactNode;
  defaultOpen?: boolean;
  testId?: string;
};

export function CollapsiblePreview({
  children,
  defaultOpen = false,
  testId = 'preview-toggle',
}: CollapsiblePreviewProps) {
  const t = useTranslations('editor.preview');
  const [open, setOpen] = useState(defaultOpen);

  return (
    <section
      aria-label={t('label')}
      className="rounded-lg border border-border bg-card/40 p-3"
      data-testid="collapsible-preview"
    >
      <button
        type="button"
        className="flex w-full items-center justify-between gap-2 text-left text-sm font-semibold"
        aria-expanded={open}
        data-testid={testId}
        onClick={() => setOpen((value) => !value)}
      >
        <span>{t('title')}</span>
        <span className="text-xs font-medium text-primary">
          {open ? t('hide') : t('show')}
        </span>
      </button>
      {open ? <div className="mt-3">{children}</div> : null}
    </section>
  );
}
