'use client';

import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
  Skeleton,
  Tooltip,
  TooltipContent,
  TooltipTrigger,
} from '@posts/ui';
import { Building2 } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState } from 'react';

import { OPEN_CREATE_WORKSPACE_EVENT } from './nav-model';

import { CreateWorkspaceForm } from '@/features/workspace/components/create-workspace-form';
import { useMe } from '@/shared/hooks/use-me';

type WorkspaceSwitcherProps = {
  currentWorkspaceId: string;
  compact?: boolean;
};

export function WorkspaceSwitcher({ currentWorkspaceId, compact = false }: WorkspaceSwitcherProps) {
  const t = useTranslations('workspaceSwitcher');
  const router = useRouter();
  const { data, isLoading } = useMe();
  const [open, setOpen] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const compactRootRef = useRef<HTMLDivElement>(null);

  const memberships = data?.memberships ?? [];

  useEffect(() => {
    const openDialog = () => setOpen(true);
    window.addEventListener(OPEN_CREATE_WORKSPACE_EVENT, openDialog);
    return () => window.removeEventListener(OPEN_CREATE_WORKSPACE_EVENT, openDialog);
  }, []);

  useEffect(() => {
    if (!menuOpen) {
      return;
    }
    const onDocClick = (event: MouseEvent) => {
      if (compactRootRef.current && !compactRootRef.current.contains(event.target as Node)) {
        setMenuOpen(false);
      }
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onDocClick);
      document.removeEventListener('keydown', onKey);
    };
  }, [menuOpen]);

  const value = memberships.some((m) => m.workspaceId === currentWorkspaceId)
    ? currentWorkspaceId
    : (memberships[0]?.workspaceId ?? currentWorkspaceId);
  const currentName =
    memberships.find((membership) => membership.workspaceId === value)?.workspaceName ?? t('placeholder');
  const compactLabel = `${t('label')}: ${currentName}`;

  const createDialog = (
    <Dialog open={open} onOpenChange={setOpen}>
      {compact ? null : (
        <DialogTrigger asChild>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className="w-full justify-start px-1 text-xs"
            data-testid="create-workspace-open"
          >
            {t('create')}
          </Button>
        </DialogTrigger>
      )}
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t('createTitle')}</DialogTitle>
          <DialogDescription>{t('createDescription')}</DialogDescription>
        </DialogHeader>
        <CreateWorkspaceForm onSuccess={() => setOpen(false)} />
      </DialogContent>
    </Dialog>
  );

  if (isLoading) {
    return (
      <div className="space-y-2" data-testid="workspace-switcher-loading">
        {compact ? null : <Skeleton className="h-3 w-20" />}
        <Skeleton className={compact ? 'mx-auto h-8 w-8' : 'h-10 w-full'} />
      </div>
    );
  }

  if (compact) {
    return (
      <div
        className="relative flex justify-center"
        ref={compactRootRef}
        data-testid="workspace-switcher"
        data-compact="true"
      >
        <Tooltip>
          <TooltipTrigger asChild>
            <button
              type="button"
              id="workspace-switcher"
              className="inline-flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              aria-label={compactLabel}
              title={compactLabel}
              aria-haspopup="menu"
              aria-expanded={menuOpen}
              data-testid="workspace-switcher-compact"
              onClick={() => setMenuOpen((current) => !current)}
            >
              <Building2 className="h-4 w-4" aria-hidden />
            </button>
          </TooltipTrigger>
          <TooltipContent side="right">{compactLabel}</TooltipContent>
        </Tooltip>
        {menuOpen ? (
          <div
            role="menu"
            aria-label={t('label')}
            data-testid="workspace-switcher-menu"
            className="absolute bottom-0 left-full z-50 ml-2 min-w-44 rounded-md border border-border bg-card p-1 shadow-md"
          >
            {memberships.map((membership) => (
              <button
                key={membership.workspaceId}
                type="button"
                role="menuitem"
                className="flex w-full rounded-sm px-2 py-1.5 text-left text-sm hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                onClick={() => {
                  setMenuOpen(false);
                  if (membership.workspaceId && membership.workspaceId !== currentWorkspaceId) {
                    router.push(`/app/${membership.workspaceId}`);
                  }
                }}
              >
                {membership.workspaceName}
              </button>
            ))}
            <button
              type="button"
              role="menuitem"
              className="flex w-full rounded-sm px-2 py-1.5 text-left text-sm hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              data-testid="create-workspace-open"
              onClick={() => {
                setMenuOpen(false);
                setOpen(true);
              }}
            >
              {t('create')}
            </button>
          </div>
        ) : null}
        {createDialog}
      </div>
    );
  }

  return (
    <div className="space-y-1.5" data-testid="workspace-switcher">
      <label className="px-1 text-xs font-medium text-muted-foreground" htmlFor="workspace-switcher">
        {t('label')}
      </label>
      <Select
        value={value}
        onValueChange={(next) => {
          router.push(`/app/${next}`);
        }}
      >
        <SelectTrigger id="workspace-switcher" aria-label={t('label')} className="w-full">
          <SelectValue placeholder={t('placeholder')} />
        </SelectTrigger>
        <SelectContent>
          {memberships.map((membership) => (
            <SelectItem key={membership.workspaceId} value={membership.workspaceId!}>
              {membership.workspaceName}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {createDialog}
    </div>
  );
}
