import { Suspense } from 'react';

import { StoriesListPage } from '@/features/stories/components/stories-list-page';

export default async function StoriesPage({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return (
    <Suspense fallback={<div className="p-6 text-sm text-muted-foreground">Загрузка…</div>}>
      <StoriesListPage workspaceId={workspace} />
    </Suspense>
  );
}
