import { ProfileSettingsForm } from '@/features/settings/components/profile-settings-form';

type CabinetProfileRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function CabinetProfileRoute({ params }: CabinetProfileRouteProps) {
  const { workspace } = await params;
  return <ProfileSettingsForm workspaceId={workspace} />;
}
