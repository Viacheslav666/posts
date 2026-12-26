import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { checkoutTopup, completeMockPayment } from '@/mocks/billing-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

let searchParams = new URLSearchParams();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useSearchParams: () => searchParams,
}));

import { CheckoutReturn } from './checkout-return';

describe('CheckoutReturn', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
    searchParams = new URLSearchParams();
  });

  it('loads the payment by id and links back to cabinet tariffs', async () => {
    const checkout = checkoutTopup(PERSONAL_WORKSPACE_ID, 20_000);
    completeMockPayment(checkout.paymentId!, 'succeeded');
    searchParams = new URLSearchParams({
      paymentId: checkout.paymentId!,
      workspaceId: PERSONAL_WORKSPACE_ID,
    });

    renderWithProviders(<CheckoutReturn />);

    expect(await screen.findByTestId('billing-return-success')).toBeInTheDocument();
    expect(screen.getByTestId('billing-return-back')).toHaveAttribute(
      'href',
      `/app/${PERSONAL_WORKSPACE_ID}/account?tab=plans`,
    );
  });

  it('checks payment status and wallet from the button', async () => {
    const user = userEvent.setup();
    const checkout = checkoutTopup(PERSONAL_WORKSPACE_ID, 20_000);
    searchParams = new URLSearchParams({
      paymentId: checkout.paymentId!,
      workspaceId: PERSONAL_WORKSPACE_ID,
    });

    renderWithProviders(<CheckoutReturn />);

    expect(await screen.findByTestId('billing-return-check')).toBeInTheDocument();
    await user.click(screen.getByTestId('billing-return-check'));

    await waitFor(() => {
      expect(screen.getByTestId('billing-return-success')).toBeInTheDocument();
    });
  });
});
