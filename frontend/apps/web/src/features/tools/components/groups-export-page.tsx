'use client';

import { Button, EmptyState } from '@posts/ui';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';

import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { useMe } from '@/shared/hooks/use-me';
import { getErrorMessage } from '@/shared/lib/errors';

import { downloadVkGroupsExport, exportVkGroups, type VkGroupsExportFormat } from '../api/tools-api';

function triggerDownload(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.rel = 'noopener';
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(url);
}

export function GroupsExportPage({ workspaceId }: { workspaceId: string }) {
  const me = useMe();
  const canView = useCan('channels.view', workspaceId);
  const [downloading, setDownloading] = useState<VkGroupsExportFormat | null>(null);
  const [downloadError, setDownloadError] = useState<string | null>(null);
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

  const download = async (format: VkGroupsExportFormat) => {
    setDownloadError(null);
    setDownloading(format);
    try {
      const file = await downloadVkGroupsExport(workspaceId, format);
      triggerDownload(file.blob, file.filename);
    } catch (error) {
      setDownloadError(getErrorMessage(error));
    } finally {
      setDownloading(null);
    }
  };

  return (
    <div className="space-y-4" data-testid="tools-export-page">
      <div>
        <h1 className="text-2xl font-semibold">Экспорт списка групп</h1>
        <p className="mt-1 text-sm text-muted-foreground">
          ID, название, ссылка и число подписчиков для групп VK. Метод groups.get отдаёт не больше 1000
          администрируемых сообществ за один запрос.
        </p>
      </div>
      {exportQuery.isError ? (
        <p className="text-sm text-destructive" role="alert">
          {getErrorMessage(exportQuery.error)}
        </p>
      ) : null}
      {downloadError ? (
        <p className="text-sm text-destructive" role="alert">
          {downloadError}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button
          type="button"
          onClick={() => void download('csv')}
          disabled={items.length === 0 || downloading != null}
          data-testid="tools-export-download"
        >
          {downloading === 'csv' ? 'Готовим CSV…' : 'Скачать CSV'}
        </Button>
        <Button
          type="button"
          variant="outline"
          onClick={() => void download('xlsx')}
          disabled={items.length === 0 || downloading != null}
          data-testid="tools-export-download-xlsx"
        >
          {downloading === 'xlsx' ? 'Готовим XLSX…' : 'Скачать XLSX'}
        </Button>
      </div>
      <div className="overflow-x-auto rounded-lg border border-border">
        <table className="w-full text-left text-sm">
          <thead className="bg-muted">
            <tr>
              <th className="px-3 py-2">ID группы</th>
              <th className="px-3 py-2">Наименование группы</th>
              <th className="px-3 py-2">Ссылка на группу</th>
              <th className="px-3 py-2">Количество подписчиков</th>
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
                <td className="px-3 py-2">{item.membersCount ?? ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
