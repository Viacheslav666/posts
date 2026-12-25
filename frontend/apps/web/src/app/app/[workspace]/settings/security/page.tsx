import { redirect } from 'next/navigation';

type SecuritySettingsRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function SecuritySettingsRoute({ params }: SecuritySettingsRouteProps) {
  const { workspace } = await params;
  redirect(`/app/${workspace}/account?tab=settings&section=security`);
}
