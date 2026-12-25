import { ResolveIdPage } from '@/features/tools/components/resolve-id-page';

type RouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function ResolveIdRoute({ params }: RouteProps) {
  const { workspace } = await params;
  return <ResolveIdPage workspaceId={workspace} />;
}
