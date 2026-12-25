import { RuleDetailPage } from '@/features/grabber/components/rule-detail-page';

type RuleRouteProps = {
  params: Promise<{ workspace: string; ruleId: string }>;
  searchParams: Promise<{ tab?: string | string[] }>;
};

export default async function WorkspaceGrabberRulePage({ params, searchParams }: RuleRouteProps) {
  const { workspace, ruleId } = await params;
  const query = await searchParams;
  const raw = query.tab;
  const tab = Array.isArray(raw) ? raw[0] : raw;
  return <RuleDetailPage workspaceId={workspace} ruleId={ruleId} initialTab={tab} />;
}
