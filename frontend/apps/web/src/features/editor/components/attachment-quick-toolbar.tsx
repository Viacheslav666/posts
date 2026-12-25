'use client';

import { Button } from '@posts/ui';
import {
  FileText,
  Image as ImageIcon,
  Link2,
  MapPin,
  MessageSquare,
  Music,
  Video,
  Vote,
  Copyright,
} from 'lucide-react';
import { useTranslations } from 'next-intl';
import type { ReactNode } from 'react';

export type AttachmentQuickAction =
  | 'photo'
  | 'video'
  | 'document'
  | 'audio'
  | 'poll'
  | 'geo'
  | 'copyright'
  | 'firstComment'
  | 'vkLink';

type AttachmentQuickToolbarProps = {
  onAction: (action: AttachmentQuickAction) => void;
};

const ACTIONS: { id: AttachmentQuickAction; icon: ReactNode }[] = [
  { id: 'photo', icon: <ImageIcon className="h-4 w-4" aria-hidden /> },
  { id: 'video', icon: <Video className="h-4 w-4" aria-hidden /> },
  { id: 'document', icon: <FileText className="h-4 w-4" aria-hidden /> },
  { id: 'audio', icon: <Music className="h-4 w-4" aria-hidden /> },
  { id: 'poll', icon: <Vote className="h-4 w-4" aria-hidden /> },
  { id: 'geo', icon: <MapPin className="h-4 w-4" aria-hidden /> },
  { id: 'copyright', icon: <Copyright className="h-4 w-4" aria-hidden /> },
  { id: 'firstComment', icon: <MessageSquare className="h-4 w-4" aria-hidden /> },
  { id: 'vkLink', icon: <Link2 className="h-4 w-4" aria-hidden /> },
];

export function AttachmentQuickToolbar({ onAction }: AttachmentQuickToolbarProps) {
  const t = useTranslations('editor.attachmentsToolbar');

  return (
    <div
      role="toolbar"
      aria-label={t('label')}
      className="flex flex-nowrap items-center gap-1 overflow-x-auto rounded-md border border-border bg-card/40 px-2 py-1"
      data-testid="attachment-quick-toolbar"
    >
      {ACTIONS.map((action) => (
        <Button
          key={action.id}
          type="button"
          size="icon"
          variant="ghost"
          className="h-8 w-8 shrink-0"
          title={t(action.id)}
          aria-label={t(action.id)}
          data-testid={`attachment-quick-${action.id}`}
          onClick={() => onAction(action.id)}
        >
          {action.icon}
        </Button>
      ))}
    </div>
  );
}

export function focusEditorSection(elementId: string) {
  const node = document.getElementById(elementId);
  if (!node) return;
  node.scrollIntoView({ behavior: 'smooth', block: 'center' });
  if (node instanceof HTMLElement) {
    const focusable = node.matches('input, textarea, select, button')
      ? node
      : node.querySelector<HTMLElement>('input, textarea, select, button');
    focusable?.focus();
  }
}
