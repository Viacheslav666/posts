import { Suspense } from 'react';

import { BotsPage } from '@/features/bots/components/bots-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceBotsPage({ params }: PageProps) {
  const { workspace } = await params;
  return (
    <Suspense fallback={<p className="text-sm text-muted-foreground">Загрузка…</p>}>
      <BotsPage workspaceId={workspace} />
    </Suspense>
  );
}
