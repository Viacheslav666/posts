import { screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { patchWallet } from '@/mocks/billing-store';
import { PERSONAL_WORKSPACE_ID, setWorkspaceBilling } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import type { PermissionAction } from '@/shared/lib/permissions';
import { renderWithProviders } from '@/test/render';

const canMap: Partial<Record<PermissionAction, boolean>> = {};

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: PermissionAction) => canMap[action] ?? false,
}));

import { HeaderPlanChip } from './header-plan-chip';

describe('HeaderPlanChip', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    canMap['billing.view'] = true;
  });

  it('shows a readable tariff name instead of the raw daily_12 code', async () => {
    patchWallet(PERSONAL_WORKSPACE_ID, { planCode: 'daily_12' });
    setWorkspaceBilling(PERSONAL_WORKSPACE_ID, { planCode: 'daily_12' });

    renderWithProviders(<HeaderPlanChip workspaceId={PERSONAL_WORKSPACE_ID} />);

    expect(await screen.findByTestId('header-plan-chip')).toHaveTextContent('До 12 групп');
    expect(screen.getByTestId('header-plan-chip')).not.toHaveTextContent('daily_12');
  });
});
