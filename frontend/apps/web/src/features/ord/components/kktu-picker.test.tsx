import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { beforeEach, describe, expect, it } from 'vitest';

import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { KktuPicker } from './kktu-picker';

function StatefulKktuPicker() {
  const [value, setValue] = useState('');
  return <KktuPicker value={value} onChange={setValue} />;
}

describe('KktuPicker', () => {
  beforeEach(() => {
    setAccessToken('msw.access.token');
  });

  it('opens a single combobox, filters codes, and writes the selected label into the input', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StatefulKktuPicker />);

    const input = screen.getByTestId('ad-kktu');
    expect(input.tagName).toBe('INPUT');
    expect(screen.queryByRole('combobox')).toBe(input);
    expect(document.querySelector('select[data-testid="ad-kktu"]')).toBeNull();
    expect(screen.queryByTestId('ad-kktu-search')).not.toBeInTheDocument();
    expect(screen.queryByTestId('ad-kktu-results')).not.toBeInTheDocument();

    await user.click(input);
    expect(await screen.findByTestId('ad-kktu-results')).toBeInTheDocument();
    expect(await screen.findByTestId('ad-kktu-option-1.1.1')).toBeInTheDocument();
    expect(screen.getByTestId('ad-kktu-option-1.1.2')).toBeInTheDocument();

    await user.clear(input);
    await user.type(input, 'Услуги');
    await waitFor(() => {
      expect(screen.getByTestId('ad-kktu-option-1.1.2')).toBeInTheDocument();
    });
    expect(screen.queryByTestId('ad-kktu-option-1.1.1')).not.toBeInTheDocument();

    await user.click(screen.getByTestId('ad-kktu-option-1.1.2'));
    await waitFor(() => {
      expect(screen.getByTestId('ad-kktu')).toHaveValue('1.1.2 Услуги');
    });
    expect(screen.queryByTestId('ad-kktu-results')).not.toBeInTheDocument();
    expect(document.querySelectorAll('select')).toHaveLength(0);
  });
});
