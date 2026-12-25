import { WallDeletePage } from '@/features/tools/components/wall-delete-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WallDeleteRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <WallDeletePage workspaceId={workspace} />;
}
