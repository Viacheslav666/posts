import { Suspense } from 'react';

import { ChannelsPage } from '@/features/channels/components/channels-page';

type ChannelsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceChannelsPage({ params }: ChannelsRouteProps) {
  const { workspace } = await params;
  return (
    <Suspense fallback={<div className="p-6 text-sm text-muted-foreground">Загрузка…</div>}>
      <ChannelsPage workspaceId={workspace} />
    </Suspense>
  );
}
