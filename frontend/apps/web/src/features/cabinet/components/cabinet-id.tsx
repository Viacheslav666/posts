'use client';

import { toast } from '@posts/ui';
import { Copy } from 'lucide-react';

import { useMe } from '@/shared/hooks/use-me';

export function CabinetId() {
  const { data: me } = useMe();
  const id = me?.id;
  if (!id) {
    return null;
  }
  return (
    <div className="flex flex-wrap items-center gap-2 rounded-md border border-border bg-muted/30 px-3 py-2" data-testid="cabinet-id">
      <span className="text-sm text-muted-foreground">ID личного кабинета</span>
      <code className="text-sm font-medium text-foreground">{id}</code>
      <button
        type="button"
        className="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        onClick={() => {
          void navigator.clipboard.writeText(id).then(() => {
            toast({ title: 'ID скопирован' });
          });
        }}
      >
        <Copy className="h-3.5 w-3.5" aria-hidden />
        Скопировать
      </button>
    </div>
  );
}
