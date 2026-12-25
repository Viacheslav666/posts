import { AutopubCommunitiesPage } from '@/features/autopub/components/communities-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function AutopubCommunitiesRoute({ params }: PageProps) {
  const { workspace } = await params;
  return <AutopubCommunitiesPage workspaceId={workspace} />;
}
