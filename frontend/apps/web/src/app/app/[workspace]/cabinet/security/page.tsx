import { SecuritySettingsPanel } from '@/features/settings/components/security-settings-panel';

type CabinetSecurityRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function CabinetSecurityRoute({ params }: CabinetSecurityRouteProps) {
  const { workspace } = await params;
  return <SecuritySettingsPanel workspaceId={workspace} />;
}
