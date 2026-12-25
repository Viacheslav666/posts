import { GrabberArchivePage } from '@/features/grabber/components/grabber-archive-page';

type ArchiveRouteProps = {
  params: Promise<{ workspace: string }>;
};

export default async function WorkspaceGrabberArchivePage({ params }: ArchiveRouteProps) {
  const { workspace } = await params;
  return <GrabberArchivePage workspaceId={workspace} />;
}
