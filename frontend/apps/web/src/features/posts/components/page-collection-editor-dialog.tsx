'use client';

import type { Channel, ChannelSet } from '@posts/api-client';
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Input,
} from '@posts/ui';
import { useEffect, useMemo, useState } from 'react';

import { channelTypeLabel } from '@/features/channels/model/channel-type-label';

import { BATCH_CHANNEL_LIMIT } from '../model/batch-schedule';

type PageCollectionEditorDialogProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  channels: Channel[];
  initial?: ChannelSet | null;
  busy?: boolean;
  onSave: (input: { name: string; channelIds: string[] }) => void;
  labels: {
    createTitle: string;
    editTitle: string;
    description: string;
    nameLabel: string;
    namePlaceholder: string;
    searchPlaceholder: string;
    selected: string;
    empty: string;
    save: string;
    cancel: string;
    limit: string;
  };
};

export function PageCollectionEditorDialog({
  open,
  onOpenChange,
  channels,
  initial,
  busy = false,
  onSave,
  labels,
}: PageCollectionEditorDialogProps) {
  const [name, setName] = useState('');
  const [selected, setSelected] = useState<string[]>([]);
  const [query, setQuery] = useState('');

  useEffect(() => {
    if (!open) {
      return;
    }
    setName(initial?.name ?? '');
    setSelected(initial?.channelIds ?? []);
    setQuery('');
  }, [open, initial]);

  const filtered = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('ru-RU');
    const list = channels.filter((channel) => channel.id && channel.status !== 'disabled');
    if (!q) {
      return list;
    }
    return list.filter((channel) => {
      const title = (channel.title ?? '').toLocaleLowerCase('ru-RU');
      const username = (channel.username ?? '').toLocaleLowerCase('ru-RU');
      const type = channelTypeLabel(channel.type).toLocaleLowerCase('ru-RU');
      return title.includes(q) || username.includes(q) || type.includes(q);
    });
  }, [channels, query]);

  const toggle = (id: string) => {
    setSelected((current) => {
      if (current.includes(id)) {
        return current.filter((item) => item !== id);
      }
      if (current.length >= BATCH_CHANNEL_LIMIT) {
        return current;
      }
      return [...current, id];
    });
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-lg" data-testid="page-collection-editor">
        <DialogHeader>
          <DialogTitle>{initial ? labels.editTitle : labels.createTitle}</DialogTitle>
          <DialogDescription>{labels.description}</DialogDescription>
        </DialogHeader>
        <div className="space-y-3">
          <label className="flex flex-col gap-1.5 text-sm">
            <span className="font-medium">{labels.nameLabel}</span>
            <Input
              value={name}
              onChange={(event) => setName(event.target.value)}
              placeholder={labels.namePlaceholder}
              data-testid="page-collection-name"
            />
          </label>
          <Input
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder={labels.searchPlaceholder}
            data-testid="page-collection-search"
          />
          <p className="text-xs text-muted-foreground">
            {labels.selected}: {selected.length}. {labels.limit}
          </p>
          {filtered.length === 0 ? (
            <p className="text-sm text-muted-foreground">{labels.empty}</p>
          ) : (
            <ul className="max-h-64 space-y-1 overflow-y-auto rounded-md border border-border p-2">
              {filtered.map((channel) => (
                <li key={channel.id}>
                  <label className="flex cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 hover:bg-muted/60">
                    <input
                      type="checkbox"
                      checked={selected.includes(channel.id!)}
                      onChange={() => toggle(channel.id!)}
                    />
                    <span className="min-w-0 flex-1 truncate text-sm">
                      {channel.title ?? channel.username ?? channel.id}
                    </span>
                    <span className="shrink-0 text-xs text-muted-foreground">
                      {channelTypeLabel(channel.type)}
                    </span>
                  </label>
                </li>
              ))}
            </ul>
          )}
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
            {labels.cancel}
          </Button>
          <Button
            type="button"
            disabled={busy || name.trim().length < 1 || selected.length < 1}
            data-testid="page-collection-save"
            onClick={() => onSave({ name: name.trim(), channelIds: selected })}
          >
            {labels.save}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
