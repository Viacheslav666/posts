import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { createDefaultAdMarking } from '@/features/editor/model/defaults';
import type { AdMarking } from '@posts/api-client';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import type { PermissionAction } from '@/shared/lib/permissions';
import { renderWithProviders } from '@/test/render';

const canMap: Partial<Record<PermissionAction, boolean>> = {
  'posts.ad.schedule': true,
  'ord.view': true,
};

vi.mock('@/shared/hooks/use-can', () => ({
  useCan: (action: PermissionAction) => canMap[action] ?? false,
  useWorkspaceRole: () => 'owner',
}));

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
}));

import { AdMarkingForm } from './ad-marking-form';

function StatefulAdForm({ hasOrdConnection }: { hasOrdConnection: boolean }) {
  const [ad, setAd] = useState<AdMarking>(createDefaultAdMarking());
  return (
    <AdMarkingForm
      workspaceId={PERSONAL_WORKSPACE_ID}
      enabled
      ad={ad}
      provider="vk_ord"
      hasOrdConnection={hasOrdConnection}
      eridStatus="missing"
      onEnabledChange={vi.fn()}
      onAdChange={setAd}
      onProviderChange={vi.fn()}
    />
  );
}

describe('AdMarkingForm', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
  });

  it('shows ORD block warning and validates INN', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StatefulAdForm hasOrdConnection={false} />);

    expect(screen.getByTestId('ad-ord-not-configured')).toBeInTheDocument();
    const inn = screen.getByTestId('ad-inn');
    await user.type(inn, '1234567890');
    await waitFor(() => {
      expect(screen.getByTestId('ad-inn-error')).toBeInTheDocument();
    });
  });

  it('loads KKTU dictionary options when ORD is connected', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StatefulAdForm hasOrdConnection />);

    const kktu = await screen.findByTestId('ad-kktu');
    expect(kktu.tagName).toBe('INPUT');
    expect(document.querySelector('select[data-testid="ad-kktu"]')).toBeNull();
    await user.click(kktu);
    expect(await screen.findByRole('option', { name: /1\.1\.1/ })).toBeInTheDocument();
    await user.click(screen.getByRole('option', { name: /1\.1\.1/ }));
    await waitFor(() => {
      expect(screen.getByTestId('ad-kktu')).toHaveValue('1.1.1 Товары');
    });
    expect(screen.queryByTestId('ad-kktu-results')).not.toBeInTheDocument();
    expect(screen.getByTestId('ad-org-type').querySelector('option[value="self_employed"]')).not.toBeNull();
    expect(screen.getByTestId('ad-dadata-fill')).toBeInTheDocument();
  });

  it('exposes six placement modes and vk_menu warning', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StatefulAdForm hasOrdConnection />);

    const placement = await screen.findByTestId('ad-placement');
    for (const value of [
      'vk_menu',
      'text_start',
      'text_end',
      'vk_menu_and_text_end',
      'click_link_start',
      'click_link_end',
    ]) {
      expect(placement.querySelector(`option[value="${value}"]`)).not.toBeNull();
    }

    await user.selectOptions(placement, 'vk_menu');
    expect(await screen.findByTestId('ad-vk-menu-unsupported')).toBeInTheDocument();
    expect(screen.getByTestId('ad-placement-preview')).toBeInTheDocument();
  });

  it('prefills remembered ORD fields when a known INN is entered', async () => {
    const user = userEvent.setup();
    const { upsertOrdInnMemory } = await import('@/mocks/ord-store');
    upsertOrdInnMemory(PERSONAL_WORKSPACE_ID, {
      inn: '7707083893',
      advertiserName: 'ООО Память',
      orgType: 'juridical',
      kktuCodes: ['1.1.1'],
    });
    renderWithProviders(<StatefulAdForm hasOrdConnection />);

    await user.type(screen.getByTestId('ad-inn'), '7707083893');
    expect(await screen.findByTestId('ad-inn-memory-apply')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByTestId('ad-advertiser-name')).toHaveValue('ООО Память');
    });
  });

  it('toggles social and foreign flags and shows foreign fields', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StatefulAdForm hasOrdConnection />);

    await user.click(screen.getByTestId('ad-social-ad'));
    await user.click(screen.getByTestId('ad-social-ad-quota'));
    await user.click(screen.getByTestId('ad-is-foreign'));
    expect(await screen.findByTestId('ad-foreign-inn')).toBeInTheDocument();
    expect(screen.getByTestId('ad-arir-link')).toBeInTheDocument();
  });
});
