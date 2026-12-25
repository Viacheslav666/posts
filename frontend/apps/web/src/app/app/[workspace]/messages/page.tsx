import { CommunityMessagesPage } from '@/features/community-messages/components/community-messages-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceCommunityMessagesPage({ params }: PageProps) {
  const { workspace } = await params;
  return <CommunityMessagesPage workspaceId={workspace} />;
}
