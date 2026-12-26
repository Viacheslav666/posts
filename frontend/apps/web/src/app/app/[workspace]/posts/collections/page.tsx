import { PageCollectionsPage } from '@/features/posts/components/page-collections-page';

export default async function PageCollectionsRoute({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return <PageCollectionsPage workspaceId={workspace} />;
}
