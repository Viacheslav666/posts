import { CommunityMessagesCallback } from '@/features/community-messages/components/community-messages-callback';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceCommunityMessagesCallbackPage({ params }: PageProps) {
  const { workspace } = await params;
  return <CommunityMessagesCallback workspaceId={workspace} />;
}
