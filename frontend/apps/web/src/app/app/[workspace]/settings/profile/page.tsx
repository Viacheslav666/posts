import { redirect } from 'next/navigation';

type ProfileSettingsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function ProfileSettingsRoute({ params }: ProfileSettingsRouteProps) {
  const { workspace } = await params;
  redirect(`/app/${workspace}/account?tab=settings&section=profile`);
}
