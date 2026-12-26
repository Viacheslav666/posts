import { WallAuditFindingsPage } from '@/features/tools/components/wall-audit-findings-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WallAuditFindingsRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <WallAuditFindingsPage workspaceId={workspace} />;
}
