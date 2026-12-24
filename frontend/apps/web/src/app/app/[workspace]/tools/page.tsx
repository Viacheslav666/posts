import { ToolsHubPage } from '@/features/tools/components/tools-hub-page';

type ToolsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function ToolsRoute({ params }: ToolsRouteProps) {
  const { workspace } = await params;
  return <ToolsHubPage workspaceId={workspace} />;
}
