import { CabinetPage } from '@/features/cabinet/components/cabinet-page';

type CabinetRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function CabinetRoute({ params }: CabinetRouteProps) {
  const { workspace } = await params;
  return <CabinetPage workspaceId={workspace} />;
}
