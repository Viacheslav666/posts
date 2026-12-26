'use client';

import type { CalendarItem } from '@posts/api-client';
import {
  CalendarEventCard,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@posts/ui';
import { format } from 'date-fns';
import { ru } from 'date-fns/locale';
import { useTranslations } from 'next-intl';

import { AdLabel } from '@/features/posts/components/ad-label';

import { calendarContentKind, calendarItemAt, channelTitlesForItem } from '../model/filters';

type DayDetailsDialogProps = {
  dayKey: string | null;
  items: CalendarItem[];
  channelTitlesById: Map<string, string>;
  onOpenChange: (open: boolean) => void;
  onEventClick: (id: string) => void;
};

function formatEventTime(iso?: string): string {
  if (!iso) return '';
  return format(new Date(iso), 'HH:mm');
}

function formatDayTitle(dayKey: string): string {
  const [year, month, day] = dayKey.split('-').map(Number);
  if (!year || !month || !day) return dayKey;
  return format(new Date(year, month - 1, day), 'd MMMM yyyy', { locale: ru });
}

export function DayDetailsDialog({
  dayKey,
  items,
  channelTitlesById,
  onOpenChange,
  onEventClick,
}: DayDetailsDialogProps) {
  const t = useTranslations('calendar');
  const dateLabel = dayKey ? formatDayTitle(dayKey) : '';

  return (
    <Dialog open={Boolean(dayKey)} onOpenChange={onOpenChange}>
      <DialogContent data-testid="calendar-day-details">
        <DialogHeader>
          <DialogTitle>{t('dayDetails.title', { date: dateLabel })}</DialogTitle>
          <DialogDescription>{t('dayDetails.description')}</DialogDescription>
        </DialogHeader>
        {items.length === 0 ? (
          <p className="text-sm text-muted-foreground" data-testid="calendar-day-details-empty">
            {t('dayDetails.empty')}
          </p>
        ) : (
          <div className="flex max-h-[24rem] flex-col gap-2 overflow-y-auto">
            {items.map((item) => (
              <CalendarEventCard
                key={item.id}
                time={formatEventTime(calendarItemAt(item))}
                badge={<AdLabel ad={item.ad} />}
                title={item.title ?? t('untitled')}
                networks={item.networks}
                groups={channelTitlesForItem(item, channelTitlesById)}
                status={item.status}
                contentKind={calendarContentKind(item)}
                storyLabel={t('storyBadge')}
                onClick={() => item.id && onEventClick(item.id)}
              />
            ))}
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
