import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '@/test/render';

import { AttachmentQuickToolbar } from './attachment-quick-toolbar';

describe('AttachmentQuickToolbar', () => {
  it('renders one row of icon buttons with Russian tooltips', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    renderWithProviders(<AttachmentQuickToolbar onAction={onAction} />);

    expect(screen.getByTestId('attachment-quick-toolbar')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Фото' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Видео' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Документ/файл' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Аудио/VK-вложение' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Опрос' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Геолокация' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Источник (copyright)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Первый комментарий' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Ссылка/товар/статья VK' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Опрос' }));
    expect(onAction).toHaveBeenCalledWith('poll');
  });
});
