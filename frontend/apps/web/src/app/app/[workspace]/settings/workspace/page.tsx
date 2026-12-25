import { redirect } from 'next/navigation';

type WorkspaceSettingsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceSettingsRoute({ params }: WorkspaceSettingsRouteProps) {
  const { workspace } = await params;
  redirect(`/app/${workspace}/account?tab=settings&section=workspace`);
}
