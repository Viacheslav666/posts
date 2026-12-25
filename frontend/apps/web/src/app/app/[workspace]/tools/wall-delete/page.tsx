import { DeleteToolPage } from '@/features/tools/components/delete-tool-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WallDeleteRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <DeleteToolPage workspaceId={workspace} kind="wall" />;
}
