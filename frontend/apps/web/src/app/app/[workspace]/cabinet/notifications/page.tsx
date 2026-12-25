import { NotificationSettingsForm } from '@/features/notifications/components/notification-settings-form';

type CabinetNotificationsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function CabinetNotificationsRoute({ params }: CabinetNotificationsRouteProps) {
  const { workspace } = await params;
  return <NotificationSettingsForm workspaceId={workspace} />;
}
