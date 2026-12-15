import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';

import { AdLabel } from './ad-label';

it('marks ads independently of ERID and hides the label for ordinary posts', () => {
  const { rerender } = render(<AdLabel ad />);
  expect(screen.getByText('Реклама')).toBeVisible();
  rerender(<AdLabel ad={false} />);
  expect(screen.queryByText('Реклама')).toBeNull();
});
