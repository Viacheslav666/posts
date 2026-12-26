import { WallAuditPage } from '@/features/tools/components/wall-audit-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WallAuditRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <WallAuditPage workspaceId={workspace} />;
}
