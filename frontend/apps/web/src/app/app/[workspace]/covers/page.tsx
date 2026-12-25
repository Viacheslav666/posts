import { CoversPage } from '@/features/covers/components/covers-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceCoversPage({ params }: PageProps) {
  const { workspace } = await params;
  return <CoversPage workspaceId={workspace} />;
}
