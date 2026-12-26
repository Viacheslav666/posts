import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '@/test/render';

import { ChannelPicker } from './channel-picker';

const channels = [
  {
    id: 'ch-1',
    name: 'Новости',
    network: 'vk' as const,
    projectName: 'Основной',
  },
  {
    id: 'ch-2',
    name: 'Анонсы',
    network: 'tg' as const,
    projectName: 'Основной',
  },
];

describe('ChannelPicker', () => {
  it('collapses the community list and shows the selected count', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ChannelPicker channels={channels} selectedIds={['ch-1', 'ch-2']} onChange={vi.fn()} />,
    );

    expect(screen.getByLabelText('Сообщества')).toBeInTheDocument();
    expect(screen.getByText('Куда публиковать')).toBeInTheDocument();
    expect(screen.getByPlaceholderText('Поиск сообществ')).toBeInTheDocument();
    expect(screen.getByText('Новости')).toBeInTheDocument();
    await user.click(screen.getByTestId('channel-picker-toggle'));
    expect(screen.queryByText('Новости')).not.toBeInTheDocument();
    expect(screen.getByText('Выбрано групп: 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Показать все сообщества' })).toBeInTheDocument();

    await user.click(screen.getByTestId('channel-picker-toggle'));
    expect(screen.getByText('Новости')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Свернуть список' })).toBeInTheDocument();
  });

  it('counts only communities that exist in the picker', () => {
    renderWithProviders(
      <ChannelPicker channels={channels} selectedIds={['missing-id']} onChange={vi.fn()} />,
    );
    expect(screen.getByText('Выбрано: 0')).toBeInTheDocument();
    const boxes = screen.getByLabelText('Сообщества').querySelectorAll('input[type="checkbox"]');
    expect([...boxes].some((box) => (box as HTMLInputElement).checked)).toBe(false);
  });
});
