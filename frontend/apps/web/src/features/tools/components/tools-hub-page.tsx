'use client';

import { EmptyState, Skeleton } from '@posts/ui';
import { Wrench } from 'lucide-react';
import Link from 'next/link';

import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';

const TOOLS = [
  {
    href: 'resolve-id',
    title: 'Узнать ID группы / пользователя',
    description: 'Ссылка, короткое имя или @упоминание превращаются в числовой ID, тип, имя и аватар.',
  },
  {
    href: 'wall-delete',
    title: 'Удаление постов со стены',
    description: 'Очистка стены сообщества, профиля или выбранных ссылок. Фильтры по дате, вложениям, показателям и словам.',
  },
  {
    href: 'photos-delete',
    title: 'Удаление фотографий ВК',
    description: 'Стена, профиль или свой альбом. Можно ограничить период и количество.',
  },
  {
    href: 'videos-delete',
    title: 'Удаление видеозаписей ВК',
    description: 'Фильтр по дате, ключевому слову и лимиту, затем фоновое удаление с прогрессом.',
  },
  {
    href: 'members-cleanup',
    title: 'Чистка удалённых и забаненных участников',
    description: 'Находит собачек и заблокированные аккаунты и исключает их из сообщества.',
  },
  {
    href: 'community-audit',
    title: 'Аудит сообщества',
    description: 'Сводка по участникам, стене, фото и видео подключённого сообщества.',
  },
  {
    href: 'groups-export',
    title: 'Экспорт списка групп',
    description: 'ID, короткое имя и ссылка для подключённых и администрируемых групп.',
  },
  {
    href: 'wall-audit',
    title: 'Робот проверки стен сообществ',
    description:
      'Обходит стены сообществ по очереди за выбранный период, ищет триггерные слова и рекламные посты с ERID.',
  },
  {
    href: 'wall-audit/findings',
    title: 'Посты на проверку',
    description: 'Найденные подозрительные и рекламные посты: скрыть, удалить выбранные или удалить всё кроме рекламы.',
  },
] as const;

export function ToolsHubPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  if (me.isLoading) {
    return <Skeleton className="h-40 w-full" />;
  }
  if (!canView) {
    return (
      <EmptyState
        icon={<Wrench className="h-6 w-6" aria-hidden />}
        title="Нет доступа"
        description="Недостаточно прав для просмотра инструментов."
      />
    );
  }

  return (
    <div className="space-y-6" data-testid="tools-hub-page">
      <div>
        <h1 className="text-2xl font-semibold">Полезные инструменты</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          Админские инструменты VK. Массовые удаления идут с паузой около 450 мс между запросами (не больше 3
          запросов в секунду для пользовательского токена). За один запуск: до 1000 постов, до 1000 фото, до 200
          видео и до 500 участников.
        </p>
      </div>
      <div className="grid gap-3 md:grid-cols-2">
        {TOOLS.map((tool) => (
          <Link
            key={tool.href}
            href={`/app/${workspaceId}/tools/${tool.href}`}
            data-testid={`tools-card-${tool.href}`}
            className="rounded-lg border border-border p-4 hover:bg-muted"
          >
            <h2 className="font-medium">{tool.title}</h2>
            <p className="mt-1 text-sm text-muted-foreground">{tool.description}</p>
          </Link>
        ))}
      </div>
    </div>
  );
}
