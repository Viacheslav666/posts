import { Clapperboard, FileText } from 'lucide-react';
import type { ButtonHTMLAttributes } from 'react';
import { forwardRef } from 'react';

import { cn } from '../lib/utils';

import { NetworkIcon, type SocialNetwork } from './network-icon';

const STATUS_DOT: Record<string, string> = {
  draft: 'bg-[hsl(var(--status-draft))]',
  scheduled: 'bg-[hsl(var(--status-scheduled))]',
  publishing: 'bg-[hsl(var(--status-publishing))]',
  published: 'bg-[hsl(var(--status-published))]',
  failed: 'bg-[hsl(var(--status-failed))]',
  paused: 'bg-[hsl(var(--status-paused))]',
  review: 'bg-[hsl(var(--status-review))]',
  partially_published: 'bg-[hsl(var(--status-publishing))]',
  pending_approval: 'bg-[hsl(var(--status-review))]',
  archived: 'bg-[hsl(var(--status-draft))]',
};

function toSocialNetwork(network: string): SocialNetwork | null {
  switch (network) {
    case 'vk':
      return 'vk';
    case 'tg':
    case 'telegram':
      return 'telegram';
    case 'ok':
      return 'ok';
    case 'max':
      return 'max';
    case 'rutube':
      return 'rutube';
    default:
      return null;
  }
}

export type CalendarEventCardProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  time: string;
  title: string;
  networks?: string[];
  groups?: string[];
  status?: string;
  contentKind?: 'post' | 'story';
  selected?: boolean;
  badge?: React.ReactNode;
  storyLabel?: string;
};

export const CalendarEventCard = forwardRef<HTMLButtonElement, CalendarEventCardProps>(
  function CalendarEventCard(
    {
      time,
      title,
      networks = [],
      groups = [],
      status = 'draft',
      contentKind = 'post',
      selected = false,
      badge,
      storyLabel = 'История',
      className,
      type = 'button',
      ...props
    },
    ref,
  ) {
    const dot = STATUS_DOT[status] ?? STATUS_DOT.draft;
    const icons = networks
      .map(toSocialNetwork)
      .filter((n): n is SocialNetwork => n !== null);
    const isStory = contentKind === 'story';
    const KindIcon = isStory ? Clapperboard : FileText;

    return (
      <button
        ref={ref}
        type={type}
        data-testid="calendar-event"
        data-status={status}
        data-content-kind={contentKind}
        className={cn(
          'flex w-full flex-col gap-0.5 rounded-md border border-border border-l-4 bg-background px-2 py-1.5 text-left text-xs shadow-sm transition-colors',
          'hover:bg-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
          isStory
            ? 'border-l-indigo-500 bg-indigo-500/10'
            : 'border-l-emerald-500 bg-emerald-500/5',
          selected && 'ring-2 ring-ring',
          className,
        )}
        {...props}
      >
        <span className="flex items-center gap-1.5">
          <KindIcon
            className={cn(
              'h-3 w-3 shrink-0',
              isStory ? 'text-indigo-600 dark:text-indigo-300' : 'text-emerald-600 dark:text-emerald-300',
            )}
            aria-hidden
            data-testid={isStory ? 'calendar-story-icon' : 'calendar-post-icon'}
          />
          <span className={cn('h-1.5 w-1.5 shrink-0 rounded-full', dot)} aria-hidden />
          <span className="font-medium tabular-nums text-muted-foreground">{time}</span>
          {isStory ? (
            <span
              className="rounded bg-indigo-500/15 px-1 py-0.5 text-[9px] font-semibold tracking-wide text-indigo-700 dark:text-indigo-300"
              data-testid="calendar-story-badge"
            >
              {storyLabel}
            </span>
          ) : null}
          {icons.length > 0 ? (
            <span className="ml-auto flex items-center gap-0.5">
              {icons.map((network) => (
                <NetworkIcon
                  key={network}
                  network={network}
                  size="sm"
                  className="h-4 w-4 text-[8px]"
                />
              ))}
            </span>
          ) : null}
        </span>
        {badge}
        <span className="line-clamp-2 font-medium leading-snug text-foreground">{title}</span>
        {groups.length > 0 ? (
          <span
            className="line-clamp-2 text-[11px] font-medium leading-snug text-foreground/80"
            data-testid="calendar-event-groups"
            title={groups.join(', ')}
          >
            {groups.join(', ')}
          </span>
        ) : (
          <span className="text-[11px] text-muted-foreground" data-testid="calendar-event-groups">
            Сообщество не указано
          </span>
        )}
      </button>
    );
  },
);
