'use client';

import { useQuery } from '@tanstack/react-query';

import { getWallet } from '@/features/billing/api/billing-api';
import { subscriptionCaption } from '@/features/cabinet/model/subscription-caption';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';

type SubscriptionCaptionProps = {
  workspaceId: string;
};

export function SubscriptionCaption({ workspaceId }: SubscriptionCaptionProps) {
  const canView = useCan('billing.view', workspaceId);
  const walletQuery = useQuery({
    queryKey: queryKeys.billing.wallet(workspaceId),
    queryFn: () => getWallet(workspaceId),
    enabled: canView,
    staleTime: 30_000,
  });
  const caption = canView ? subscriptionCaption(walletQuery.data) : null;
  if (!caption) {
    return null;
  }
  return (
    <p className="px-1 text-xs text-muted-foreground" data-testid="subscription-caption">
      {caption}
    </p>
  );
}
