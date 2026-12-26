'use client';

import { Button, EmptyState } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';

import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { exportVkGroups } from '../api/tools-api';

export function GroupsExportPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const exportQuery = useQuery({
    queryKey: queryKeys.tools.exportGroups(workspaceId),
    queryFn: () => exportVkGroups(workspaceId),
    enabled: canView,
  });

  if (me.isLoading) {
    return <EmptyState title="Загрузка" description="Проверяем доступ к инструменту." />;
  }
  if (!canView) {
    return <EmptyState title="Нет доступа" description="Недостаточно прав для этого инструмента." />;
  }

  const items = exportQuery.data?.items ?? [];

  const download = () => {
    const header = 'id,name,screenName,url,source';
    const rows = items.map((item) =>
      [item.id, item.name, item.screenName, item.url, item.source]
        .map((value) => `"${String(value ?? '').replaceAll('"', '""')}"`)
        .join(','),
    );
    const blob = new Blob([[header, ...rows].join('\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'vk-groups.csv';
    link.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-4" data-testid="tools-export-page">
      <div>
        <h1 className="text-2xl font-semibold">Экспорт списка групп</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          ID, короткое имя и ссылка для групп VK. Метод groups.get отдаёт не больше 1000 администрируемых
          сообществ за один запрос.
        </p>
      </div>
      {exportQuery.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(exportQuery.error)}
        </p>
      ) : null}
      <Button type="button" onClick={download} disabled={items.length === 0} data-testid="tools-export-download">
        Скачать CSV
      </Button>
      <div className="overflow-x-auto rounded-lg border border-border">
        <table className="w-full text-left text-sm">
          <thead className="bg-muted">
            <tr>
              <th className="px-3 py-2">ID</th>
              <th className="px-3 py-2">Название</th>
              <th className="px-3 py-2">Ссылка</th>
            </tr>
          </thead>
          <tbody>
            {items.map((item) => (
              <tr key={`${item.source}-${item.id}`} className="border-t border-border">
                <td className="px-3 py-2">{item.id}</td>
                <td className="px-3 py-2">{item.name}</td>
                <td className="px-3 py-2">
                  {item.url ? (
                    <a className="text-primary underline" href={item.url} target="_blank" rel="noreferrer">
                      {item.url}
                    </a>
                  ) : null}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
