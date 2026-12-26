import { PostsBatchHubPage } from '@/features/posts/components/posts-batch-hub-page';

export default async function PostsBatchRoute({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return <PostsBatchHubPage workspaceId={workspace} />;
}
