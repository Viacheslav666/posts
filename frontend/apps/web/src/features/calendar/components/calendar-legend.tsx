'use client';

import { Clapperboard, FileText } from 'lucide-react';
import { useTranslations } from 'next-intl';

export function CalendarLegend() {
  const t = useTranslations('calendar');

  return (
    <div
      className="flex flex-wrap items-center gap-3 text-xs text-muted-foreground"
      data-testid="calendar-legend"
      aria-label={t('legend.label')}
    >
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2.5 w-2.5 rounded-full bg-emerald-500" aria-hidden />
        <FileText className="h-3 w-3 text-emerald-600" aria-hidden />
        {t('legend.posts')}
      </span>
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2.5 w-2.5 rounded-full bg-indigo-500" aria-hidden />
        <Clapperboard className="h-3 w-3 text-indigo-600" aria-hidden />
        {t('legend.stories')}
      </span>
    </div>
  );
}
