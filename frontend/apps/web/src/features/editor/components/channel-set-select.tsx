'use client';

import { useQuery } from '@tanstack/react-query';
import { useTranslations } from 'next-intl';

import { listChannelSets } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';

type ChannelSetSelectProps = {
  workspaceId: string;
  availableIds: string[];
  onApply: (ids: string[]) => void;
};

export function ChannelSetSelect({ workspaceId, availableIds, onApply }: ChannelSetSelectProps) {
  const t = useTranslations('editor.channels');
  const setsQuery = useQuery({
    queryKey: queryKeys.channels.sets(workspaceId),
    queryFn: () => listChannelSets(workspaceId),
  });
  const sets = setsQuery.data?.items ?? [];
  const available = new Set(availableIds);

  if (sets.length === 0) {
    return null;
  }

  return (
    <label className="flex flex-col gap-1 text-sm">
      <span className="text-xs font-medium text-muted-foreground">{t('sets')}</span>
      <select
        className="h-9 w-full rounded-md border border-input bg-background px-3 text-sm"
        aria-label={t('sets')}
        data-testid="channel-set-select"
        defaultValue=""
        onChange={(event) => {
          const setId = event.target.value;
          event.target.value = '';
          if (!setId) {
            return;
          }
          const selected = sets.find((item) => item.id === setId);
          const ids = (selected?.channelIds ?? []).filter((id) => available.has(id));
          onApply(ids);
        }}
      >
        <option value="">{t('setsPlaceholder')}</option>
        {sets.map((item) => (
          <option key={item.id} value={item.id}>
            {item.name}
          </option>
        ))}
      </select>
    </label>
  );
}
