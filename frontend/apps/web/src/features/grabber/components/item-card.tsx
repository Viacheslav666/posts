'use client';

import Link from 'next/link';
import type { GrabberItem } from '@posts/api-client';
import { Badge, Button, cn } from '@posts/ui';
import { useTranslations } from 'next-intl';

type ItemCardProps = {
  names: ReadonlyMap<string | undefined, string | undefined>;
  item: GrabberItem;
  selected: boolean;
  canModerate: boolean;
  onToggle: (id: string) => void;
  onApprove: (id: string) => void;
  onReject: (id: string) => void;
  onEdit: (item: GrabberItem) => void;
  busy?: boolean;
};

export function ItemCard({
  names,
  item,
  selected,
  canModerate,
  onToggle,
  onApprove,
  onReject,
  onEdit,
  busy,
}: ItemCardProps) {
  const t = useTranslations('grabber.queue');
  const id = item.id!;
  const pending = item.status === 'pending_moderation';
  const noTargets = item.targetChannelIds?.length === 0;
  const failed = item.status === 'publish_failed';
  const failureCode = failed ? failureReasonCode(item.skipReason) : null;

  return (
    <article
      data-testid={`grabber-item-${id}`}
      className={cn('space-y-3 border-b border-border py-4 last:border-b-0', selected && 'bg-muted/40')}
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 items-start gap-3">
          {canModerate && pending ? (
            <input
              type="checkbox"
              className="mt-1 h-4 w-4"
              checked={selected}
              onChange={() => onToggle(id)}
              aria-label={t('selectItem')}
              data-testid={`grabber-item-select-${id}`}
            />
          ) : null}
          <div className="min-w-0 space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <Badge variant={failed ? 'failed' : pending ? 'scheduled' : 'published'}>
                {t(`itemStatus.${item.status ?? 'pending_moderation'}`)}
              </Badge>
              <span className="text-xs text-muted-foreground">{item.sourceName ?? item.sourceNetwork}</span>
              {item.detectedAt ? (
                <time className="text-xs text-muted-foreground" dateTime={item.detectedAt}>
                  {new Date(item.detectedAt).toLocaleString('ru-RU')}
                </time>
              ) : null}
            </div>
            {failureCode ? (
              <p className="text-xs text-destructive" data-testid={`grabber-item-failure-${id}`}>
                {t(`failureReason.${failureCode}`)}
              </p>
            ) : null}
            <p className="whitespace-pre-wrap text-sm text-foreground">
              {(item.contentText ?? '').slice(0, 420)}
              {(item.contentText?.length ?? 0) > 420 ? '…' : ''}
            </p>
            <div className="flex flex-wrap gap-3 text-xs">
              {item.sourcePermalink ? (
                <a
                  href={item.sourcePermalink}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="text-primary underline-offset-2 hover:underline"
                >
                  {t('original')}
                </a>
              ) : null}
              {pending && Boolean(item.targetChannelIds?.length) && (
                <details>
                  <summary>Получатели ({item.targetChannelIds?.length})</summary>
                  <p className="max-h-40 overflow-auto">
                    {item.targetChannelIds?.map((id) => names.get(id) ?? id).join(', ')}
                  </p>
                </details>
              )}
              {noTargets && <span role="alert">Все группы исключены из граббера</span>}
              {item.postId ? (
                <Link className="underline" href={`/app/${item.workspaceId}/posts/${item.postId}`}>
                  Результаты по группам
                </Link>
              ) : null}
            </div>
          </div>
        </div>
        {canModerate && pending ? (
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              disabled={busy || noTargets}
              onClick={() => onApprove(id)}
              data-testid={`grabber-approve-${id}`}
            >
              {item.targetChannelIds && item.targetChannelIds.length > 1
                ? 'Одобрить для ' + item.targetChannelIds.length + ' групп'
                : t('approve')}
            </Button>
            <Button
              size="sm"
              variant="outline"
              disabled={busy || noTargets}
              onClick={() => onEdit(item)}
              data-testid={`grabber-edit-${id}`}
            >
              {t('editApprove')}
            </Button>
            <Button
              size="sm"
              variant="destructive"
              disabled={busy}
              onClick={() => onReject(id)}
              data-testid={`grabber-reject-${id}`}
            >
              {t('reject')}
            </Button>
          </div>
        ) : null}
        {canModerate && failed ? (
          <Button
            size="sm"
            variant="outline"
            disabled={busy}
            onClick={() => onApprove(id)}
            data-testid={`grabber-retry-${id}`}
          >
            {t('retry')}
          </Button>
        ) : null}
      </div>
    </article>
  );
}

const FAILURE_CODES = [
  'video_external',
  'video_private',
  'video_unavailable',
  'video_not_downloadable',
  'video_too_large',
  'no_token',
] as const;

function failureReasonCode(skipReason: string | undefined): string {
  const code = skipReason?.startsWith('video_reupload_failed:')
    ? skipReason.slice('video_reupload_failed:'.length)
    : '';
  return (FAILURE_CODES as readonly string[]).includes(code) ? code : 'other';
}
