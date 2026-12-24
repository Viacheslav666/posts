import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { server } from '@/mocks/server';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { PlanPicker } from './plan-picker';

describe('PlanPicker', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
  });

  it('shows a Russian toast when the plan change fails with an English API detail', async () => {
    const user = userEvent.setup();
    server.use(
      http.post('*/api/v1/billing/plan/change', () =>
        HttpResponse.json(
          {
            title: 'Payment required',
            detail: 'Insufficient balance for one day',
            status: 402,
            code: 'validation_failed',
          },
          { status: 402, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );

    renderWithProviders(
      <PlanPicker workspaceId={PERSONAL_WORKSPACE_ID} currentPlanCode="free" canManage />,
    );

    await user.click(await screen.findByTestId('billing-plan-select-daily_6'));

    expect(
      await screen.findByText(
        'Недостаточно средств на балансе для оплаты одного дня тарифа. Пополните баланс.',
      ),
    ).toBeInTheDocument();
    expect(screen.queryByText('Insufficient balance for one day')).not.toBeInTheDocument();
  });
});
