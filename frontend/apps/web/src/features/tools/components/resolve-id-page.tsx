'use client';

import type { VkToolsResolveResponse } from '@posts/api-client';
import { Avatar, AvatarFallback, AvatarImage, Button, EmptyState, Input } from '@posts/ui';
import { useMutation } from '@tanstack/react-query';
import { Copy } from 'lucide-react';
import { useState } from 'react';

import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { resolveVkId } from '../api/tools-api';

function typeLabel(type?: string) {
  if (type === 'page') return 'паблик';
  if (type === 'event') return 'встреча';
  if (type === 'group') return 'группа';
  return 'пользователь';
}

function originalAddress(result: VkToolsResolveResponse) {
  if (result.originalUrl) return result.originalUrl;
  const id = result.id ?? 0;
  if (result.type === 'page') return `https://vk.ru/public${id}`;
  if (result.type === 'event') return `https://vk.ru/event${id}`;
  if (result.type === 'group') return `https://vk.ru/club${id}`;
  return `https://vk.ru/id${id}`;
}

function CopyRow({ label, value, testId }: { label: string; value: string; testId: string }) {
  const [copied, setCopied] = useState(false);

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div className="flex flex-col gap-2 rounded-md border border-border px-3 py-2 sm:flex-row sm:items-center sm:justify-between">
      <div className="min-w-0">
        <p className="text-xs text-muted-foreground">{label}</p>
        <p className="break-all font-medium" data-testid={testId}>
          {value}
        </p>
      </div>
      <Button type="button" size="sm" variant="outline" onClick={() => void copy()} data-testid={`${testId}-copy`}>
        <Copy className="mr-1 h-4 w-4" aria-hidden />
        {copied ? 'Скопировано' : 'Копировать'}
      </Button>
    </div>
  );
}

export function ResolveIdPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const [query, setQuery] = useState('');
  const [result, setResult] = useState<VkToolsResolveResponse | null>(null);
  const mutation = useMutation({
    mutationFn: () => resolveVkId(workspaceId, query),
    onSuccess: setResult,
  });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  const isUser = result?.type === 'user';
  const displayUrl = result?.url ?? (result?.screenName ? `https://vk.ru/${result.screenName}` : '');

  return (
    <div className="mx-auto max-w-xl space-y-4" data-testid="tools-resolve-page">
      <div>
        <h1 className="text-2xl font-semibold">Узнать ID группы / пользователя</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Вставьте ссылку VK, короткое имя или @упоминание. Запрос идёт через подключённый аккаунт VK.
        </p>
      </div>
      <form
        className="flex gap-2"
        onSubmit={(event) => {
          event.preventDefault();
          mutation.mutate();
        }}
      >
        <Input
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="https://vk.com/durov, club1 или @durov"
          data-testid="tools-resolve-input"
        />
        <Button type="submit" disabled={!query.trim() || mutation.isPending} data-testid="tools-resolve-submit">
          Найти
        </Button>
      </form>
      {mutation.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(mutation.error)}
        </p>
      ) : null}
      {result ? (
        <div className="space-y-4 rounded-lg border border-border p-4" data-testid="tools-resolve-result">
          <div className="flex items-center gap-4">
            <Avatar className="h-20 w-20">
              {result.avatarUrl ? <AvatarImage src={result.avatarUrl} alt="" /> : null}
              <AvatarFallback className="text-xl">{(result.name ?? '?').slice(0, 1)}</AvatarFallback>
            </Avatar>
            <div>
              <p className="text-lg font-semibold">{result.name}</p>
              <p className="text-sm text-muted-foreground">Тип: {typeLabel(result.type)}</p>
            </div>
          </div>
          <div className="space-y-2">
            <CopyRow
              label={isUser ? 'ID пользователя' : 'ID группы'}
              value={String(result.id ?? '')}
              testId="tools-resolve-id"
            />
            <CopyRow label="owner_id" value={String(result.ownerId ?? '')} testId="tools-resolve-owner-id" />
            <CopyRow label="Оригинальный адрес" value={originalAddress(result)} testId="tools-resolve-original-url" />
            <CopyRow label="Отображаемый адрес" value={displayUrl} testId="tools-resolve-display-url" />
          </div>
          <p className="text-sm text-muted-foreground">
            ID определяется напрямую через VK и работает для страниц пользователей, групп, пабликов и встреч.
          </p>
        </div>
      ) : null}
    </div>
  );
}
