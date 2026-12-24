import { describe, expect, it } from 'vitest';

import { createDefaultAdMarking } from '@/features/editor/model/defaults';

import { validateAdMarkingClient } from './ad-marking-validation';

describe('validateAdMarkingClient', () => {
  it('requires address, amounts and accepts self_employed', () => {
    const ad = {
      ...createDefaultAdMarking(),
      advertiserName: 'Иван Иванов',
      inn: '500100732259',
      orgType: 'self_employed' as const,
      kktuCodes: ['1.1.1'],
      contractDate: '2026-01-15',
      amount: 100,
      contractAmount: 100,
      address: '',
    };
    expect(validateAdMarkingClient(ad).address).toBe('addressRequired');

    const filled = { ...ad, address: 'Москва, ул. Тверская, 1' };
    expect(validateAdMarkingClient(filled)).toEqual({});
  });
});
