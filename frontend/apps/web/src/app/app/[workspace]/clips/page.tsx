import { ClipsListPage } from '@/features/posts/components/clips-list-page';

export default async function ClipsRoute({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return <ClipsListPage workspaceId={workspace} />;
}
