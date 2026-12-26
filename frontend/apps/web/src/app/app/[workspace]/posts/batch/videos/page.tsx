import { BatchUploadPage } from '@/features/posts/components/batch-upload-page';

export default async function BatchVideosRoute({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return <BatchUploadPage workspaceId={workspace} kind="videos" />;
}
