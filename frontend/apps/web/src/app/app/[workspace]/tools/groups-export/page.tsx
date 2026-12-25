import { GroupsExportPage } from '@/features/tools/components/groups-export-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function GroupsExportRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <GroupsExportPage workspaceId={workspace} />;
}
