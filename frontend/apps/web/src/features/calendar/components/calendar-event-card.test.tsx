import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { CalendarEventCard } from '@posts/ui';

describe('CalendarEventCard', () => {
  it('marks posts with an emerald accent and post icon', () => {
    render(<CalendarEventCard time="10:30" title="Анонс релиза" status="scheduled" networks={['vk']} />);
    const card = screen.getByTestId('calendar-event');
    expect(card).toHaveAttribute('data-content-kind', 'post');
    expect(card.className).toContain('border-l-emerald-500');
    expect(screen.getByTestId('calendar-post-icon')).toBeInTheDocument();
    expect(screen.queryByTestId('calendar-story-badge')).not.toBeInTheDocument();
  });

  it('marks stories with an indigo accent, icon and compact badge', () => {
    render(
      <CalendarEventCard
        time="20:00"
        title="Вечерняя история VK"
        status="scheduled"
        networks={['vk']}
        contentKind="story"
      />,
    );
    const card = screen.getByTestId('calendar-event');
    expect(card).toHaveAttribute('data-content-kind', 'story');
    expect(card.className).toContain('border-l-indigo-500');
    expect(screen.getByTestId('calendar-story-icon')).toBeInTheDocument();
    expect(screen.getByTestId('calendar-story-badge')).toHaveTextContent('История');
  });
});
