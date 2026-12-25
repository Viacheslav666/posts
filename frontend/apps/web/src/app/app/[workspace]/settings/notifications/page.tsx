import { redirect } from 'next/navigation';

type SettingsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function NotificationSettingsRedirect({ params }: SettingsRouteProps) {
  const { workspace } = await params;
  redirect(`/app/${workspace}/cabinet/notifications`);
}
