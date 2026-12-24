import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '@/test/render';

import { TargetMultiPicker } from './target-multi-picker';

const channels = Array.from({ length: 1000 }, (_, index) => ({
  id: `ch-${index}`,
  workspaceId: 'ws',
  network: (['vk', 'tg', 'ok', 'max'] as const)[index % 4],
  title: `Канал ${index}`,
  username: `channel_${index}`,
  externalId: String(index),
  status: 'active' as const,
  type: 'group' as const,
}));

describe('TargetMultiPicker', () => {
  it('finds a channel among 1000 without rendering the full list', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithProviders(
      <TargetMultiPicker channels={channels} value={[]} onChange={onChange} excludeChannelId="ch-0" />,
    );

    expect(screen.getByRole('heading', { name: 'Куда публикуем' })).toBeInTheDocument();
    expect(screen.getAllByRole('option').length).toBeLessThanOrEqual(40);
    expect(screen.queryByTestId('crosspost-target-ch-0')).not.toBeInTheDocument();

    await user.type(screen.getByTestId('crosspost-target-search'), '999');
    expect(screen.getByTestId('crosspost-target-ch-999')).toBeInTheDocument();
    await user.click(screen.getByTestId('crosspost-target-ch-999'));
    expect(onChange).toHaveBeenCalledWith(['ch-999']);
  });

  it('selects every matching channel and keeps previous targets', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithProviders(
      <TargetMultiPicker channels={channels} value={['ch-1']} onChange={onChange} />,
    );

    await user.type(screen.getByTestId('crosspost-target-search'), 'Канал 99');
    await user.click(screen.getByTestId('crosspost-target-select-found'));
    const next = onChange.mock.calls[0]?.[0] as string[];
    expect(next).toContain('ch-1');
    expect(next).toContain('ch-99');
    expect(next.length).toBeGreaterThan(2);
  });
});
