import { redirect } from 'next/navigation';

type NotificationSettingsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function NotificationSettingsRoute({ params }: NotificationSettingsRouteProps) {
  const { workspace } = await params;
  redirect(`/app/${workspace}/account?tab=settings&section=notifications`);
}
