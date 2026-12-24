import { PostEditor } from '@/features/editor/components/post-editor';

type EditPostPageProps = {
  params: Promise<{ workspace: string; postId: string }>;
};

export default async function EditPostPage({ params }: EditPostPageProps) {
  const { workspace, postId } = await params;
  return <PostEditor workspaceId={workspace} postId={postId} draftId={`edit-${postId}`} />;
}
