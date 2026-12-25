import { ContestsPage } from '@/features/contests/components/contests-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function ContestsRoutePage({ params }: PageProps) {
  const { workspace } = await params;
  return <ContestsPage workspaceId={workspace} />;
}
