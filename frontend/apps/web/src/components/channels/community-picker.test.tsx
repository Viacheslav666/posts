import type { Channel } from '@posts/api-client';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { CommunityPicker, matchCommunities, parseVkGroupId } from './community-picker';

const communities: Channel[] = [
  { id: 'ch-1', title: 'Новости бренда', username: 'brand_news', externalId: '-1001', status: 'active' },
  { id: 'ch-2', title: 'Витрина', username: 'shop', externalId: '-2002', status: 'active' },
  { id: 'ch-3', title: 'Архив', username: 'archive', externalId: '3003', status: 'active' },
];

describe('matchCommunities', () => {
  it('filters by title and id without regard to case', () => {
    expect(matchCommunities(communities, 'ВИТРИНА').map((item) => item.id)).toEqual(['ch-2']);
    expect(matchCommunities(communities, '2002').map((item) => item.id)).toEqual(['ch-2']);
    expect(matchCommunities(communities, '@brand_news').map((item) => item.id)).toEqual(['ch-1']);
  });
});

describe('parseVkGroupId', () => {
  it('reads a numeric group id with or without a leading minus', () => {
    expect(parseVkGroupId('-501')).toBe(501);
    expect(parseVkGroupId('501')).toBe(501);
    expect(parseVkGroupId('club501')).toBeUndefined();
  });
});

describe('CommunityPicker', () => {
  it('filters instantly and supports multi-select actions', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<CommunityPicker mode="multiple" communities={communities} value={['ch-1']} onChange={onChange} />);

    expect(screen.getByTestId('community-picker-count')).toHaveTextContent('Выбрано: 1 из 3');
    await user.type(screen.getByTestId('community-picker-search'), 'витрина');
    expect(screen.getByTestId('community-picker-item-ch-2')).toBeInTheDocument();
    expect(screen.queryByTestId('community-picker-item-ch-1')).not.toBeInTheDocument();

    await user.click(screen.getByTestId('community-picker-select-found'));
    expect(onChange).toHaveBeenCalledWith(['ch-1', 'ch-2']);

    await user.click(screen.getByTestId('community-picker-clear'));
    expect(onChange).toHaveBeenCalledWith([]);
  });

  it('selects a single community from search results', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<CommunityPicker communities={communities} value="" onChange={onChange} />);

    await user.type(screen.getByTestId('community-picker-search'), '3003');
    await user.click(screen.getByRole('radio', { name: /Архив/ }));
    expect(onChange).toHaveBeenCalledWith('ch-3');
  });
});
