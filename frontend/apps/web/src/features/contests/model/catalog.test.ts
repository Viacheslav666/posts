import { describe, expect, it } from 'vitest';

import { CONTEST_SUBTITLE, CORE_MECHANICS, CURRENT_BANNERS, THEME_PRESETS } from './catalog';

describe('contest catalog copy', () => {
  it('keeps required catalog structure without em-dash', () => {
    expect(CONTEST_SUBTITLE).toBe('Увеличиваем продажи в группах ВКонтакте с помощью конкурсов.');
    expect(CORE_MECHANICS).toHaveLength(10);
    expect(CURRENT_BANNERS.map((item) => item.title)).toEqual([
      'Зимняя рулетка',
      'Новогодние предсказания',
      'Поиск новогодних подарков',
    ]);
    expect(THEME_PRESETS).toHaveLength(6);
    const blob = JSON.stringify({ CONTEST_SUBTITLE, CORE_MECHANICS, CURRENT_BANNERS, THEME_PRESETS });
    expect(blob.includes('\u2014')).toBe(false);
  });
});
