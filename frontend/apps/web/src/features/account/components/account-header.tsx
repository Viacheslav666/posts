'use client';

import { Button, toast } from '@posts/ui';
import { Copy } from 'lucide-react';

import type { AccountOverview } from '../api/account-api';

type AccountHeaderProps = {
  overview?: AccountOverview;
};

export function AccountHeader({ overview }: AccountHeaderProps) {
  const cabinetId = overview?.cabinetId != null ? String(overview.cabinetId) : overview?.userId ?? '';

  const copyId = async () => {
    if (!cabinetId) {
      return;
    }
    try {
      await navigator.clipboard.writeText(cabinetId);
      toast({ title: 'ID скопирован' });
    } catch {
      toast({ title: 'Не удалось скопировать ID' });
    }
  };

  return (
    <header
      className="flex flex-col gap-3 rounded-xl border border-border bg-card p-4 sm:flex-row sm:items-start sm:justify-between"
      data-testid="account-header"
    >
      <div className="space-y-1">
        <p className="text-sm text-muted-foreground">Личный кабинет</p>
        <div className="flex flex-wrap items-center gap-2">
          <h1 className="font-display text-3xl font-semibold tracking-tight text-foreground" data-testid="account-cabinet-id">
            ID {cabinetId || '...'}
          </h1>
          <Button type="button" size="sm" variant="outline" onClick={() => void copyId()} data-testid="account-copy-id">
            <Copy className="mr-1 h-4 w-4" aria-hidden />
            Скопировать
          </Button>
        </div>
        {overview?.vkId ? (
          <p className="text-sm text-muted-foreground" data-testid="account-vkid">
            VKID: {overview.vkId}
          </p>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground sm:text-right" data-testid="account-email">
        {overview?.email ?? ''}
      </p>
    </header>
  );
}
