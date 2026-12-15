import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';

import { GroupPicker } from './group-picker';

const groups = Array.from({ length: 3000 }, (_, i) => ({
  id: String(i),
  externalId: String(i),
  title: 'Группа ' + i,
  status: 'active' as const,
}));

it('finds the last group without rendering every option', () => {
  const change = vi.fn();
  render(<GroupPicker groups={groups} selected={[]} onChange={change} />);
  fireEvent.click(screen.getByText(/Группа: Все группы/));
  expect(screen.getAllByRole('radio')).toHaveLength(40);
  fireEvent.change(screen.getByLabelText('Поиск групп'), { target: { value: '2999' } });
  fireEvent.click(screen.getByRole('radio'));
  expect(change).toHaveBeenCalledWith(['2999']);
});

it('keeps previous targets when adding all matches on subsequent pages', () => {
  const change = vi.fn();
  render(<GroupPicker multiple groups={groups} selected={['0']} onChange={change} />);
  fireEvent.click(screen.getByText(/Выбрано 1/));
  fireEvent.change(screen.getByLabelText('Поиск групп'), { target: { value: 'Группа 29' } });
  fireEvent.click(screen.getByText('Выбрать все найденные (111)'));
  expect(change.mock.calls[0][0]).toHaveLength(112);
  expect(change.mock.calls[0][0]).toContain('2999');
});
