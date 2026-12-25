import { Suspense } from 'react';

import { AccountPage } from '@/features/account/components/account-page';

type AccountRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceAccountRoute({ params }: AccountRouteProps) {
  const { workspace } = await params;
  return (
    <Suspense fallback={<p className="text-sm text-muted-foreground">Загрузка кабинета...</p>}>
      <AccountPage workspaceId={workspace} />
    </Suspense>
  );
}
