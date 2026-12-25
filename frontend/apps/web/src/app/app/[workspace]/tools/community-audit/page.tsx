import { CommunityAuditPage } from '@/features/tools/components/community-audit-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function CommunityAuditRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <CommunityAuditPage workspaceId={workspace} />;
}
