import { AutopubModulesPage } from '@/features/autopub/components/modules-page';

type PageProps = {
  params: Promise<{ workspace: string }>;
};

export default async function AutopubModulesRoute({ params }: PageProps) {
  const { workspace } = await params;
  return <AutopubModulesPage workspaceId={workspace} />;
}
