import { BatchUploadPage } from '@/features/posts/components/batch-upload-page';

export default async function BatchImagesRoute({
  params,
}: {
  params: Promise<{ workspace: string }>;
}) {
  const { workspace } = await params;
  return <BatchUploadPage workspaceId={workspace} kind="images" />;
}
