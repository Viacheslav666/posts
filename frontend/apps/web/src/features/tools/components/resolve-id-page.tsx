'use client';

import type { VkToolsResolveResponse } from '@posts/api-client';
import { Avatar, AvatarFallback, AvatarImage, Button, EmptyState, Input } from '@posts/ui';
import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';

import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { resolveVkId } from '../api/tools-api';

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
        <div className="flex items-center gap-3 rounded-lg border border-border p-4" data-testid="tools-resolve-result">
          <Avatar>
            {result.avatarUrl ? <AvatarImage src={result.avatarUrl} alt="" /> : null}
            <AvatarFallback>{(result.name ?? '?').slice(0, 1)}</AvatarFallback>
          </Avatar>
          <div className="space-y-1 text-sm">
            <p className="font-medium">{result.name}</p>
            <p>Тип: {result.type === 'group' ? 'группа' : 'пользователь'}</p>
            <p data-testid="tools-resolve-id">ID: {result.id}</p>
            {result.ownerId != null ? <p>owner_id: {result.ownerId}</p> : null}
            {result.url ? (
              <a className="text-primary underline" href={result.url} target="_blank" rel="noreferrer">
                {result.url}
              </a>
            ) : null}
          </div>
        </div>
      ) : null}
    </div>
  );
}
